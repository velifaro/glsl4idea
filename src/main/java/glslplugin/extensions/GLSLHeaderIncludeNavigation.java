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
import com.intellij.psi.util.PsiTreeUtil;
import glslplugin.lang.elements.preprocessor.GLSLDefineDirective;
import glslplugin.lang.elements.preprocessor.GLSLIncludeResolver;
import glslplugin.lang.elements.preprocessor.GLSLSharedHeader;
import glslplugin.lang.parser.GLSLFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class GLSLHeaderIncludeNavigation implements GotoDeclarationHandler {
    private static final Pattern INCLUDE = Pattern.compile("\\h*#\\h*include\\h*\"(\\$[^\"$]+\\$[/\\\\][^\"]+)\"");
    private static final Pattern DEFINE = Pattern.compile("\\h*#\\h*define\\b");

    @Override
    public PsiElement @Nullable [] getGotoDeclarationTargets(@Nullable PsiElement sourceElement, int offset, @NotNull Editor editor) {
        Project project = editor.getProject();
        Document document = editor.getDocument();
        if (project == null || offset < 0 || offset >= document.getTextLength()) return null;

        PsiFile file = PsiDocumentManager.getInstance(project).getPsiFile(document);
        if (file == null) return null;

        int line = document.getLineNumber(offset);
        if (file instanceof GLSLFile glslFile) {
            return findMacroTarget(glslFile, offset);
        }
        if (!file.getName().endsWith(".h")) return null;

        // The C++ PSI may treat the shader branch as inactive.
        Matcher include = INCLUDE.matcher(document.getImmutableCharSequence())
                .region(document.getLineStartOffset(line), document.getLineEndOffset(line));
        if (include.lookingAt() && offset >= include.start(1) && offset < include.end(1)) {
            VirtualFile target = GLSLIncludeResolver.resolveAlias(project, include.group(1));
            PsiFile targetFile = target == null ? null : PsiManager.getInstance(project).findFile(target);
            return targetFile == null ? null : new PsiElement[]{targetFile};
        }

        return isDefineLine(document, line) ? findMacroTarget(GLSLSharedHeader.parse(file), offset) : null;
    }

    private static PsiElement @Nullable [] findMacroTarget(GLSLFile file, int offset) {
        PsiElement identifier = file.findElementAt(offset);
        if (identifier == null) return null;

        GLSLDefineDirective define = PsiTreeUtil.getParentOfType(identifier, GLSLDefineDirective.class);
        GLSLDefineDirective target = define == null ? null : define.resolveBodyMacro(identifier);
        return target == null ? null : new PsiElement[]{target};
    }

    private static boolean isDefineLine(Document document, int line) {
        CharSequence text = document.getImmutableCharSequence();
        while (line > 0) {
            int precedingEnd = document.getLineEndOffset(line - 1);
            if (precedingEnd == document.getLineStartOffset(line - 1) || text.charAt(precedingEnd - 1) != '\\') break;
            line--;
        }
        return DEFINE.matcher(text).region(document.getLineStartOffset(line), document.getLineEndOffset(line)).lookingAt();
    }
}
