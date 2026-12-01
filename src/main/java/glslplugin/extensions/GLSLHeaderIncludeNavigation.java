package glslplugin.extensions;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import glslplugin.lang.elements.preprocessor.GLSLIncludeResolver;
import glslplugin.lang.parser.GLSLFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class GLSLHeaderIncludeNavigation implements GotoDeclarationHandler {
    private static final Pattern INCLUDE = Pattern.compile("\\h*#\\h*include\\h*\"(\\$[^\"$]+\\$[/\\\\][^\"]+)\"");

    @Override
    public PsiElement @Nullable [] getGotoDeclarationTargets(@Nullable PsiElement sourceElement, int offset, @NotNull Editor editor) {
        Project project = editor.getProject();
        Document document = editor.getDocument();
        if (project == null || offset < 0 || offset >= document.getTextLength()) return null;

        PsiFile file = PsiDocumentManager.getInstance(project).getPsiFile(document);
        if (file == null || file instanceof GLSLFile || !file.getName().endsWith(".h")) return null;

        // Read the directive from the document because C++ PSI may treat the branch as inactive.
        int line = document.getLineNumber(offset);
        Matcher include = INCLUDE.matcher(document.getImmutableCharSequence())
                .region(document.getLineStartOffset(line), document.getLineEndOffset(line));
        if (!include.lookingAt() || offset < include.start(1) || offset >= include.end(1)) return null;

        VirtualFile target = GLSLIncludeResolver.resolveAlias(project, include.group(1));
        PsiFile targetFile = target == null ? null : PsiManager.getInstance(project).findFile(target);
        return targetFile == null ? null : new PsiElement[]{targetFile};
    }
}
