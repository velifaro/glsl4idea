package glslplugin.annotation.impl;

import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.psi.impl.source.tree.LeafPsiElement;
import glslplugin.GLSLHighlighter;
import glslplugin.annotation.Annotator;
import glslplugin.lang.elements.GLSLTokenTypes;
import glslplugin.settings.GLSLIncludeAliases;
import org.jetbrains.annotations.NotNull;

public final class BuildMacroAnnotation extends Annotator<LeafPsiElement> {
    @Override
    public void annotate(LeafPsiElement token, AnnotationHolder holder) {
        if (token.getElementType() != GLSLTokenTypes.IDENTIFIER || !token.getText().startsWith("$")) return;

        if (GLSLIncludeAliases.getInstance(token.getProject()).isBuildMacrosEnabled()) {
            holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                    .textAttributes(GLSLHighlighter.GLSL_REDEFINED_TOKEN[0]).create();
        } else {
            holder.newAnnotation(HighlightSeverity.ERROR,
                    "Build macros such as $NAME are disabled in GLSL Include Paths.").create();
        }
    }

    @Override
    public @NotNull Class<LeafPsiElement> getElementType() {
        return LeafPsiElement.class;
    }
}
