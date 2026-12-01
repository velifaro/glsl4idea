package glslplugin.cmake;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Reads computed include directories from CMake File API reply (codemodel v2).
 * See <a href="https://cmake.org/cmake/help/latest/manual/cmake-file-api.7.html">cmake-file-api(7)</a>.
 */
public final class CMakeFileApiReader {
    private static final Logger LOG = Logger.getInstance(CMakeFileApiReader.class);

    /** System-independent marker of reply directory, used for VFS change detection. */
    public static final String REPLY_DIR_MARKER = "/.cmake/api/v1/reply";

    private CMakeFileApiReader() {}

    public static @NotNull Path apiDirectory(@NotNull Path buildDir) {
        return buildDir.resolve(".cmake").resolve("api").resolve("v1");
    }

    public static @NotNull Path replyDirectory(@NotNull Path buildDir) {
        return apiDirectory(buildDir).resolve("reply");
    }

    /**
     * @param buildType configuration name to prefer (for multi-config generators), may be null
     * @return include directories, deterministic order: non-system first, then system, each in codemodel order
     */
    public static @NotNull List<Path> readIncludeDirectories(@NotNull Path buildDir, @Nullable String buildType) {
        final Path replyDir = replyDirectory(buildDir);
        if (!Files.isDirectory(replyDir)) return List.of();

        try {
            final Path index = findLatestIndex(replyDir);
            if (index == null) return List.of();

            final String codemodelFile = findCodemodelFile(readJson(index));
            if (codemodelFile == null) return List.of();

            final JsonObject codemodel = readJson(replyDir.resolve(codemodelFile));
            final JsonObject paths = object(codemodel, "paths");
            final String source = paths != null ? string(paths, "source") : null;
            final Path sourceDir = source != null ? toPath(buildDir, source) : buildDir;

            final JsonObject configuration = selectConfiguration(array(codemodel, "configurations"), buildType);
            if (configuration == null) return List.of();

            final LinkedHashSet<Path> user = new LinkedHashSet<>();
            final LinkedHashSet<Path> system = new LinkedHashSet<>();
            final Map<String, JsonObject> targetCache = new HashMap<>();

            for (JsonElement targetRef : array(configuration, "targets")) {
                if (!targetRef.isJsonObject()) continue;
                final String jsonFile = string(targetRef.getAsJsonObject(), "jsonFile");
                if (jsonFile == null) continue;

                JsonObject target = targetCache.get(jsonFile);
                if (target == null) {
                    target = readJson(replyDir.resolve(jsonFile));
                    targetCache.put(jsonFile, target);
                }

                for (JsonElement group : array(target, "compileGroups")) {
                    if (!group.isJsonObject()) continue;
                    for (JsonElement include : array(group.getAsJsonObject(), "includes")) {
                        if (!include.isJsonObject()) continue;
                        final JsonObject includeObject = include.getAsJsonObject();
                        final String path = string(includeObject, "path");
                        if (path == null || path.isEmpty()) continue;
                        final Path resolved = toPath(sourceDir, path);
                        if (resolved == null) continue;

                        final JsonElement isSystem = includeObject.get("isSystem");
                        if (isSystem != null && isSystem.isJsonPrimitive() && isSystem.getAsBoolean()) {
                            system.add(resolved);
                        } else {
                            user.add(resolved);
                        }
                    }
                }
            }

            final List<Path> result = new ArrayList<>(user);
            for (Path path : system) {
                if (!user.contains(path)) result.add(path);
            }
            return List.copyOf(result);
        } catch (IOException | JsonParseException | IllegalStateException | UnsupportedOperationException e) {
            LOG.debug("Failed to read CMake File API reply in " + replyDir, e);
            return List.of();
        }
    }

    /** The newest index is the one with the lexicographically largest name (per cmake-file-api spec). */
    private static @Nullable Path findLatestIndex(@NotNull Path replyDir) throws IOException {
        try (Stream<Path> files = Files.list(replyDir)) {
            return files
                    .filter(p -> {
                        final String name = p.getFileName().toString();
                        return name.startsWith("index-") && name.endsWith(".json");
                    })
                    .max(Comparator.comparing(p -> p.getFileName().toString()))
                    .orElse(null);
        }
    }

    private static @Nullable String findCodemodelFile(@NotNull JsonObject index) {
        for (JsonElement object : array(index, "objects")) {
            if (!object.isJsonObject()) continue;
            final JsonObject o = object.getAsJsonObject();
            if (!"codemodel".equals(string(o, "kind"))) continue;
            final JsonObject version = object(o, "version");
            final JsonElement major = version != null ? version.get("major") : null;
            if (major != null && major.isJsonPrimitive() && major.getAsInt() == 2) {
                return string(o, "jsonFile");
            }
        }
        return null;
    }

    private static @Nullable JsonObject selectConfiguration(@NotNull JsonArray configurations, @Nullable String buildType) {
        JsonObject first = null;
        for (JsonElement configuration : configurations) {
            if (!configuration.isJsonObject()) continue;
            final JsonObject c = configuration.getAsJsonObject();
            if (first == null) first = c;
            if (buildType != null && buildType.equalsIgnoreCase(string(c, "name"))) {
                return c;
            }
        }
        return first;
    }

    private static @Nullable Path toPath(@NotNull Path base, @NotNull String path) {
        try {
            final Path p = Path.of(path);
            return (p.isAbsolute() ? p : base.resolve(p)).normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private static @NotNull JsonObject readJson(@NotNull Path file) throws IOException {
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            final JsonElement element = JsonParser.parseReader(reader);
            if (!element.isJsonObject()) throw new JsonParseException("Not a JSON object: " + file);
            return element.getAsJsonObject();
        }
    }

    private static @NotNull JsonArray array(@NotNull JsonObject object, @NotNull String name) {
        final JsonElement element = object.get(name);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : new JsonArray();
    }

    private static @Nullable JsonObject object(@NotNull JsonObject object, @NotNull String name) {
        final JsonElement element = object.get(name);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static @Nullable String string(@NotNull JsonObject object, @NotNull String name) {
        final JsonElement element = object.get(name);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : null;
    }
}