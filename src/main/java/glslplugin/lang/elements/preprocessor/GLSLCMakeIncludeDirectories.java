package glslplugin.cmake;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.execution.ExecutionTarget;
import com.intellij.execution.ExecutionTargetListener;
import com.intellij.execution.ExecutionTargetManager;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.openapi.util.SimpleModificationTracker;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.util.messages.MessageBusConnection;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cached include directories of the active CMake configuration, read from the CMake File API.
 * The cache is invalidated on CMake reload, active profile change, or change of File API reply files.
 */
@Service(Service.Level.PROJECT)
public final class GLSLCMakeIncludeDirectories implements Disposable {
    private final @NotNull Project project;
    private final SimpleModificationTracker modificationTracker = new SimpleModificationTracker();
    private final Object computeLock = new Object();
    private final AtomicBoolean restartScheduled = new AtomicBoolean();

    private volatile List<Path> cachedDirectories;
    /** Guarded by computeLock */
    private Set<LocalFileSystem.WatchRequest> watchRequests = Set.of();

    public GLSLCMakeIncludeDirectories(@NotNull Project project) {
        this.project = project;
        final MessageBusConnection connection = project.getMessageBus().connect(this);

        connection.subscribe(VirtualFileManager.VFS_CHANGES, new BulkFileListener() {
            @Override
            public void after(@NotNull List<? extends VFileEvent> events) {
                for (VFileEvent event : events) {
                    if (event.getPath().contains(CMakeFileApiReader.REPLY_DIR_MARKER)) {
                        invalidate();
                        return;
                    }
                }
            }
        });
        connection.subscribe(ExecutionTargetManager.TOPIC, new ExecutionTargetListener() {
            @Override
            public void activeTargetChanged(@NotNull ExecutionTarget newTarget) {
                invalidate();
            }
        });
        CLionCMakeBridge.subscribeToReloads(project, connection, this::invalidate);
    }

    public static @NotNull GLSLCMakeIncludeDirectories getInstance(@NotNull Project project) {
        return project.getService(GLSLCMakeIncludeDirectories.class);
    }

    /** Changes whenever the include directories may have changed. */
    public @NotNull ModificationTracker getModificationTracker() {
        return modificationTracker;
    }

    /** @return include directories in priority order; served from cache, File API is read only after invalidation */
    public @NotNull List<Path> getIncludeDirectories() {
        List<Path> cached = cachedDirectories;
        if (cached != null) return cached;

        synchronized (computeLock) {
            cached = cachedDirectories;
            if (cached != null) return cached;

            final long stamp = modificationTracker.getModificationCount();
            final List<Path> computed = compute();
            if (stamp == modificationTracker.getModificationCount()) {
                cachedDirectories = computed;
            }
            return computed;
        }
    }

    public void invalidate() {
        cachedDirectories = null;
        modificationTracker.incModificationCount();

        if (restartScheduled.compareAndSet(false, true)) {
            ApplicationManager.getApplication().invokeLater(() -> {
                restartScheduled.set(false);
                DaemonCodeAnalyzer.getInstance(project).restart();
            }, project.getDisposed());
        }
    }

    private @NotNull List<Path> compute() {
        final List<CLionCMakeBridge.BuildDirectory> buildDirectories = CLionCMakeBridge.activeBuildDirectories(project);
        final LinkedHashSet<Path> result = new LinkedHashSet<>();
        for (CLionCMakeBridge.BuildDirectory buildDirectory : buildDirectories) {
            result.addAll(CMakeFileApiReader.readIncludeDirectories(buildDirectory.path(), buildDirectory.buildType()));
        }
        final List<Path> directories = List.copyOf(result);
        prepareVfs(buildDirectories, directories);
        return directories;
    }

    /** Watches File API reply directories and refreshes generated include directories inside build directories. */
    private void prepareVfs(@NotNull List<CLionCMakeBridge.BuildDirectory> buildDirectories, @NotNull List<Path> includeDirectories) {
        final LocalFileSystem lfs = LocalFileSystem.getInstance();

        final List<String> watchRoots = new ArrayList<>();
        for (CLionCMakeBridge.BuildDirectory buildDirectory : buildDirectories) {
            final Path apiDir = CMakeFileApiReader.apiDirectory(buildDirectory.path());
            watchRoots.add(FileUtil.toSystemIndependentName(apiDir.toString()));
            // Load children into VFS, so that changes produce VFS events
            final VirtualFile replyDir = lfs.findFileByNioFile(CMakeFileApiReader.replyDirectory(buildDirectory.path()));
            if (replyDir != null) replyDir.getChildren();
        }
        watchRequests = lfs.replaceWatchedRoots(watchRequests, watchRoots, List.of());

        final List<VirtualFile> generatedDirs = new ArrayList<>();
        for (Path includeDir : includeDirectories) {
            for (CLionCMakeBridge.BuildDirectory buildDirectory : buildDirectories) {
                if (includeDir.startsWith(buildDirectory.path())) {
                    final VirtualFile dir = lfs.findFileByNioFile(includeDir);
                    if (dir != null) generatedDirs.add(dir);
                    break;
                }
            }
        }
        if (!generatedDirs.isEmpty()) {
            VfsUtil.markDirtyAndRefresh(true, true, true, generatedDirs.toArray(VirtualFile.EMPTY_ARRAY));
        }
    }

    @Override
    public void dispose() {
        synchronized (computeLock) {
            LocalFileSystem.getInstance().removeWatchedRoots(watchRequests);
            watchRequests = Set.of();
        }
    }
}