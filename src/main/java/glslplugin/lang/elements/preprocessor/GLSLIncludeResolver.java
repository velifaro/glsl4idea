package glslplugin.lang.elements.preprocessor;

import com.intellij.openapi.components.PathMacroManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import glslplugin.cmake.GLSLCMakeIncludeDirectories;
import glslplugin.settings.GLSLIncludeAliases;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;

/**
 * Resolves paths of {@code #include "..."} directives.
 * <p>
 * Search order (first match wins):
 * <ol>
 *     <li>{@code "$alias$/path"} - directory configured for the alias</li>
 *     <li>{@code "/path"} - source root (or content root) of the including file, then absolute file system path</li>
 *     <li>{@code "C:/path"} - absolute file system path</li>
 *     <li>{@code "path"} - directory of the including file, then include directories of the active CMake configuration</li>
 * </ol>
 */
public final class GLSLIncludeResolver {
    private GLSLIncludeResolver() {}

    public static @Nullable VirtualFile resolve(@NotNull Project project, @NotNull VirtualFile includingFile, @NotNull String path) {
        if (path.isEmpty()) return null;

        int aliasEnd = aliasEnd(path);
        if (aliasEnd >= 0) {
            String directory = GLSLIncludeAliases.getInstance(project).getAliases().get(path.substring(0, aliasEnd + 1));
            if (directory != null) {
                return resolveAlias(project, directory, path.substring(aliasEnd + 2));
            }
        }

        if (path.startsWith("/")) {
            // Existing behavior: source-root relative, falling back to the file's directory when there is no root
            VirtualFile root = sourceOrContentRoot(project, includingFile);
            if (root == null) root = includingFile.getParent();
            if (root != null) {
                VirtualFile found = findRelative(root, path);
                if (found != null) return found;
            }
            return findAbsolute(path);
        }

        if (isWindowsAbsolutePath(path)) {
            return findAbsolute(path);
        }

        VirtualFile dir = includingFile.getParent();
        if (dir != null) {
            VirtualFile found = findRelative(dir, path);
            if (found != null) return found;
        }

        LocalFileSystem lfs = LocalFileSystem.getInstance();
        for (Path includeDir : GLSLCMakeIncludeDirectories.getInstance(project).getIncludeDirectories()) {
            VirtualFile includeDirFile = lfs.findFileByNioFile(includeDir);
            if (includeDirFile == null || !includeDirFile.isDirectory()) continue;
            VirtualFile found = findRelative(includeDirFile, path);
            if (found != null) return found;
        }
        return null;
    }

    /**
     * Computes a relative include path for {@code target} that resolves back to it,
     * preferring the including file's directory, then CMake include directories.
     * @return null if no such simple path exists
     */
    public static @Nullable String computeIncludePath(@NotNull Project project, @NotNull VirtualFile includingFile, @NotNull VirtualFile target) {
        VirtualFile dir = includingFile.getParent();
        if (dir != null) {
            String relative = VfsUtilCore.getRelativePath(target, dir, '/');
            if (relative != null) return relative;
        }

        LocalFileSystem lfs = LocalFileSystem.getInstance();
        for (Path includeDir : GLSLCMakeIncludeDirectories.getInstance(project).getIncludeDirectories()) {
            VirtualFile includeDirFile = lfs.findFileByNioFile(includeDir);
            if (includeDirFile == null) continue;
            String relative = VfsUtilCore.getRelativePath(target, includeDirFile, '/');
            // Make sure the path is not shadowed by a higher-priority location
            if (relative != null && target.equals(resolve(project, includingFile, relative))) {
                return relative;
            }
        }
        return null;
    }

    public static @Nullable VirtualFile resolveAlias(@NotNull Project project, @NotNull String path) {
        int aliasEnd = aliasEnd(path);
        if (aliasEnd < 0) return null;
        String directory = GLSLIncludeAliases.getInstance(project).getAliases().get(path.substring(0, aliasEnd + 1));
        return directory == null ? null : resolveAlias(project, directory, path.substring(aliasEnd + 2));
    }

    private static @Nullable VirtualFile resolveAlias(@NotNull Project project, @NotNull String directory, @NotNull String relativePath) {
        VirtualFile root = findAliasDirectory(project, directory);
        return root == null ? null : findRelative(root, relativePath);
    }

    static @Nullable String rebindAliasPath(@NotNull Project project, @NotNull String path, @NotNull VirtualFile target) {
        int aliasEnd = aliasEnd(path);
        if (aliasEnd < 0) return null;
        String directory = GLSLIncludeAliases.getInstance(project).getAliases().get(path.substring(0, aliasEnd + 1));
        if (directory == null) return null;

        VirtualFile root = findAliasDirectory(project, directory);
        String relative = root == null ? null : VfsUtilCore.getRelativePath(target, root, '/');
        return relative == null ? null : path.substring(0, aliasEnd + 1) + "/" + relative;
    }

    private static int aliasEnd(@NotNull String path) {
        if (!path.startsWith("$")) return -1;
        int end = path.indexOf('$', 1);
        if (end <= 1 || end + 1 >= path.length()) return -1;
        char separator = path.charAt(end + 1);
        return separator == '/' || separator == '\\' ? end : -1;
    }

    private static @Nullable VirtualFile findAliasDirectory(@NotNull Project project, @NotNull String directory) {
        String path = expandAliasDirectory(project, directory);
        VirtualFile root = path == null ? null : LocalFileSystem.getInstance().findFileByPath(path);
        return root != null && root.isDirectory() ? root : null;
    }

    public static @Nullable String expandAliasDirectory(@NotNull Project project, @NotNull String directory) {
        String path = FileUtil.toSystemIndependentName(PathMacroManager.getInstance(project).expandPath(directory));
        if (!path.startsWith("/") && !isWindowsAbsolutePath(path)) {
            String basePath = project.getBasePath();
            if (basePath == null) return null;
            path = basePath + "/" + path;
        }

        return FileUtil.toCanonicalPath(path);
    }

    public static @Nullable VirtualFile sourceOrContentRoot(@NotNull Project project, @NotNull VirtualFile file) {
        ProjectFileIndex fileIndex = ProjectRootManager.getInstance(project).getFileIndex();
        VirtualFile root = fileIndex.getSourceRootForFile(file);
        return root != null ? root : fileIndex.getContentRootForFile(file);
    }

    private static boolean isWindowsAbsolutePath(@NotNull String path) {
        return path.length() >= 3
                && Character.isLetter(path.charAt(0))
                && path.charAt(1) == ':'
                && (path.charAt(2) == '/' || path.charAt(2) == '\\');
    }

    private static @Nullable VirtualFile findAbsolute(@NotNull String path) {
        VirtualFile file = LocalFileSystem.getInstance().findFileByPath(FileUtil.toSystemIndependentName(path));
        return file != null && !file.isDirectory() ? file : null;
    }

    /** Walks '/' or '\' separated path from {@code base}, handling "." and "..". */
    private static @Nullable VirtualFile findRelative(@NotNull VirtualFile base, @NotNull String path) {
        VirtualFile dir = base;
        int partBegin = 0;
        final int pathLength = path.length();
        for (int partEnd = 0; partEnd < pathLength; partEnd++) {
            final char c = path.charAt(partEnd);
            if (c != '/' && c != '\\') continue;

            final int partLength = partEnd - partBegin;
            boolean skipPart = partLength == 0 || (partLength == 1 && path.charAt(partBegin) == '.');
            if (!skipPart) {
                if (partLength == 2 && path.charAt(partBegin) == '.' && path.charAt(partBegin + 1) == '.') {
                    dir = dir.getParent();
                } else {
                    dir = dir.findChild(path.substring(partBegin, partEnd));
                    if (dir != null && !dir.isDirectory()) return null;
                }
                if (dir == null) return null;
            }
            partBegin = partEnd + 1;
        }

        final String lastPart = path.substring(partBegin);
        if (lastPart.isEmpty()) return null;
        VirtualFile file = dir.findChild(lastPart);
        return file != null && !file.isDirectory() ? file : null;
    }
}