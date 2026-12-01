package glslplugin.annotation.impl;

import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import glslplugin.annotation.Annotator;
import glslplugin.lang.elements.GLSLTokenTypes;
import glslplugin.lang.elements.declarations.GLSLTypeSpecifier;
import glslplugin.lang.elements.preprocessor.GLSLExtensions;
import org.jetbrains.annotations.NotNull;

import java.util.List;

public final class PointerExtensionAnnotation extends Annotator<GLSLTypeSpecifier> {
    private static final List<String> EXTENSIONS = List.of("GL_NV_shader_buffer_load");

    @Override
    public void annotate(GLSLTypeSpecifier type, AnnotationHolder holder) {
        PsiElement star = type.findChildByType(GLSLTokenTypes.STAR);
        if (star != null) requireEnabled(type, star.getTextRange(), holder);
    }

    static boolean requireEnabled(PsiElement site, TextRange range, AnnotationHolder holder) {
        if (GLSLExtensions.anyEnabled(site, EXTENSIONS)) return true;

        holder.newAnnotation(HighlightSeverity.ERROR, "Buffer pointers require GL_NV_shader_buffer_load.")
                .range(range).create();
        return false;
    }

    @Override
    public @NotNull Class<GLSLTypeSpecifier> getElementType() {
        return GLSLTypeSpecifier.class;
    }
}
