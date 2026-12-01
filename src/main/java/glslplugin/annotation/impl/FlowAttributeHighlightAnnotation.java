package glslplugin.annotation.impl;

import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.HighlightSeverity;
import glslplugin.GLSLHighlighter;
import glslplugin.annotation.Annotator;
import glslplugin.lang.elements.preprocessor.GLSLExtensions;
import glslplugin.lang.elements.preprocessor.GLSLFlowAttribute;
import org.jetbrains.annotations.NotNull;

import java.util.List;

public class FlowAttributeHighlightAnnotation extends Annotator<GLSLFlowAttribute> {

    @Override
    public void annotate(GLSLFlowAttribute expr, AnnotationHolder holder) {
        if (!GLSLExtensions.anyEnabled(expr, List.of("GL_EXT_control_flow_attributes"))) {
            holder.newAnnotation(HighlightSeverity.ERROR, "Control-flow attributes require GL_EXT_control_flow_attributes.").create();
        }
        holder.newSilentAnnotation(HighlightSeverity.INFORMATION).textAttributes(GLSLHighlighter.GLSL_PREPROCESSOR_DIRECTIVE[0]).create();
    }

    @NotNull
    @Override
    public Class<GLSLFlowAttribute> getElementType() {
        return GLSLFlowAttribute.class;
    }
}
