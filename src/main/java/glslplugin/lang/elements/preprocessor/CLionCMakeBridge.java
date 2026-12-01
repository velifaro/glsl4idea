package glslplugin.cmake;

import com.intellij.execution.ExecutionTarget;
import com.intellij.execution.ExecutionTargetManager;
import com.intellij.openapi.diagnostic.ControlFlowException;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.util.messages.MessageBusConnection;
import com.intellij.util.messages.Topic;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;

/**
 * Thin reflective bridge to the CLion CMake API, so the plugin keeps working (and compiling) without CLion.
 * Provides the build (generation) directory of the active CMake profile and notifications about CMake reloads.
 */
final class CLionCMakeBridge {
    private static final Logger LOG = Logger.getInstance(CLionCMakeBridge.class);

    private static final String WORKSPACE_CLASS = "com.jetbrains.cidr.cpp.cmake.workspace.CMakeWorkspace";
    private static final String WORKSPACE_LISTENER_CLASS = "com.jetbrains.cidr.cpp.cmake.workspace.CMakeWorkspaceListener";

    record BuildDirectory(@NotNull Path path, @Nullable String buildType) {}

    private CLionCMakeBridge() {}

    /** @return generation directory of the active CMake profile (or first profile if none is active), empty if not CLion */
    static @NotNull List<BuildDirectory> activeBuildDirectories(@NotNull Project project) {
        final Class<?> workspaceClass = loadClass(WORKSPACE_CLASS, project);
        if (workspaceClass == null) return List.of();

        try {
            final Object workspace = workspaceClass.getMethod("getInstance", Project.class).invoke(null, project);
            if (workspace == null) return List.of();
            final Object profileInfos = invoke(workspace, "getProfileInfos");
            if (!(profileInfos instanceof Iterable<?> infos)) return List.of();

            final String activeProfileName = activeProfileName(project);
            BuildDirectory first = null;
            for (Object info : infos) {
                final BuildDirectory directory = toBuildDirectory(info);
                if (directory == null) continue;
                if (first == null) first = directory;
                if (activeProfileName != null && activeProfileName.equals(profileName(info))) {
                    return List.of(directory);
                }
            }
            return first != null ? List.of(first) : List.of();
        } catch (InvocationTargetException e) {
            rethrowControlFlow(e.getCause());
            LOG.debug("Failed to obtain CMake profiles", e);
            return List.of();
        } catch (ReflectiveOperationException | RuntimeException e) {
            rethrowControlFlow(e);
            LOG.debug("Failed to obtain CMake profiles", e);
            return List.of();
        }
    }

    /** Calls {@code onReload} whenever CLion reports a CMake workspace event (e.g. reload finished). */
    @SuppressWarnings("unchecked")
    static void subscribeToReloads(@NotNull Project project, @NotNull MessageBusConnection connection, @NotNull Runnable onReload) {
        final Class<?> listenerClass = loadClass(WORKSPACE_LISTENER_CLASS, project);
        if (listenerClass == null || !listenerClass.isInterface()) return;

        try {
            Object topic;
            try {
                topic = listenerClass.getField("TOPIC").get(null);
            } catch (NoSuchFieldException e) {
                final Object companion = listenerClass.getField("Companion").get(null);
                topic = invoke(companion, "getTOPIC");
            }
            if (!(topic instanceof Topic<?>)) return;

            final Object listener = Proxy.newProxyInstance(listenerClass.getClassLoader(), new Class<?>[]{listenerClass}, (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return switch (method.getName()) {
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> "GLSL CMake workspace listener";
                    };
                }
                onReload.run();
                return defaultValue(method.getReturnType());
            });
            connection.subscribe((Topic<Object>) topic, listener);
        } catch (ReflectiveOperationException | RuntimeException e) {
            rethrowControlFlow(e);
            LOG.debug("Failed to subscribe to CMake workspace events", e);
        }
    }

    private static @Nullable String activeProfileName(@NotNull Project project) {
        final ExecutionTarget target = ExecutionTargetManager.getActiveTarget(project);
        try {
            final Object name = invoke(target, "getProfileName");
            return name instanceof String s ? s : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            rethrowControlFlow(e);
            return null; // Not a CMake profile target
        }
    }

    private static @Nullable String profileName(@NotNull Object profileInfo) throws ReflectiveOperationException {
        final Object profile = invoke(profileInfo, "getProfile");
        final Object name = profile != null ? invoke(profile, "getName") : null;
        return name instanceof String s ? s : null;
    }

    private static @Nullable BuildDirectory toBuildDirectory(@NotNull Object profileInfo) throws ReflectiveOperationException {
        final Object generationDir = invoke(profileInfo, "getGenerationDir");
        final Path path;
        if (generationDir instanceof File file) path = file.toPath();
        else if (generationDir instanceof Path p) path = p;
        else return null;

        String buildType = null;
        final Object profile = invoke(profileInfo, "getProfile");
        if (profile != null) {
            try {
                final Object type = invoke(profile, "getBuildType");
                if (type instanceof String s) buildType = s;
            } catch (NoSuchMethodException ignored) {
            }
        }
        return new BuildDirectory(path.toAbsolutePath().normalize(), buildType);
    }

    private static @Nullable Object invoke(@NotNull Object target, @NotNull String methodName) throws ReflectiveOperationException {
        final Method method = target.getClass().getMethod(methodName);
        try {
            return method.invoke(target);
        } catch (IllegalAccessException e) {
            if (!method.trySetAccessible()) throw e;
            return method.invoke(target);
        }
    }

    private static @Nullable Class<?> loadClass(@NotNull String name, @NotNull Project project) {
        try {
            return Class.forName(name, false, CLionCMakeBridge.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError ignored) {
        }
        // Fallback: class loader of the active CLion execution target
        try {
            final ClassLoader loader = ExecutionTargetManager.getActiveTarget(project).getClass().getClassLoader();
            return Class.forName(name, false, loader);
        } catch (ClassNotFoundException | LinkageError | RuntimeException ignored) {
            return null;
        }
    }

    private static @Nullable Object defaultValue(@NotNull Class<?> type) {
        if (!type.isPrimitive() || type == void.class) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        if (type == int.class) return 0;
        if (type == short.class) return (short) 0;
        return (byte) 0;
    }

    private static void rethrowControlFlow(@Nullable Throwable t) {
        if (t instanceof ControlFlowException && t instanceof RuntimeException re) throw re;
    }
}