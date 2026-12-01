package glslplugin.annotation.impl;

import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.HighlightSeverity;
import glslplugin.annotation.Annotator;
import glslplugin.lang.elements.GLSLElementImpl;
import glslplugin.lang.elements.GLSLElementTypes;
import glslplugin.lang.elements.declarations.GLSLTypename;
import glslplugin.lang.elements.expressions.GLSLLiteral;
import glslplugin.lang.elements.preprocessor.GLSLExtensions;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public final class ArithmeticExtensionAnnotation extends Annotator<GLSLElementImpl> {
    private static final String EXPLICIT = "GL_EXT_shader_explicit_arithmetic_types";
    private static final String SUBGROUP = "GL_EXT_shader_subgroup_extended_types";
    private static final String NV = "GL_NV_gpu_shader5";
    private static final String AMD_HALF = "GL_AMD_gpu_shader_half_float";
    private static final String STORAGE_16 = "GL_EXT_shader_16bit_storage";

    private static final Pattern SIZED_TYPE = Pattern.compile(
            "(?:(u?int|float)(8|16|32|64)_t|([iuf])(8|16|32|64)(vec[234]|mat[234](?:x[234])?))");

    private static final List<String> INT64 = List.of(EXPLICIT, EXPLICIT + "_int64", NV, "GL_ARB_gpu_shader_int64", SUBGROUP + "_int64");
    private static final Map<String, List<String>> SCALARS_AND_VECTORS = Map.of(
            "int8", List.of(EXPLICIT, EXPLICIT + "_int8", NV, "GL_EXT_shader_8bit_storage", SUBGROUP + "_int8"),
            "int16", List.of(EXPLICIT, EXPLICIT + "_int16", NV, "GL_AMD_gpu_shader_int16", STORAGE_16, SUBGROUP + "_int16"),
            "int32", List.of(EXPLICIT, EXPLICIT + "_int32", NV),
            "int64", INT64,
            "float16", List.of(EXPLICIT, EXPLICIT + "_float16", NV, AMD_HALF, STORAGE_16, SUBGROUP + "_float16"),
            "float32", List.of(EXPLICIT, EXPLICIT + "_float32", NV),
            "float64", List.of(EXPLICIT, EXPLICIT + "_float64", NV));
    private static final Map<String, List<String>> MATRICES = Map.of(
            "float16", List.of(EXPLICIT, EXPLICIT + "_float16", AMD_HALF, STORAGE_16, SUBGROUP + "_float16"),
            "float32", List.of(EXPLICIT, EXPLICIT + "_float32"),
            "float64", List.of(EXPLICIT, EXPLICIT + "_float64"));

    @Override
    public void annotate(GLSLElementImpl element, AnnotationHolder holder) {
        if (element instanceof GLSLTypename type) {
            if (type.getNode().getElementType() != GLSLElementTypes.TYPE_SPECIFIER_PRIMITIVE) return;
            String name = type.getReferencedTypeName();
            if (name == null) return;
            var matcher = SIZED_TYPE.matcher(name);
            if (!matcher.matches()) return;

            List<String> requirements;
            if (matcher.group(1) != null) {
                String kind = matcher.group(1).equals("float") ? "float" : "int";
                requirements = SCALARS_AND_VECTORS.get(kind + matcher.group(2));
            } else {
                String kind = matcher.group(3).equals("f") ? "float" : "int";
                var families = matcher.group(5).startsWith("mat") ? MATRICES : SCALARS_AND_VECTORS;
                requirements = families.get(kind + matcher.group(4));
            }
            if (requirements != null) check(type, "'" + name + "'", requirements, holder);
        } else if (element instanceof GLSLLiteral literal) {
            GLSLLiteral.Type type = literal.getLiteralType();
            if (type == GLSLLiteral.Type.INT64 || type == GLSLLiteral.Type.UINT64) {
                check(literal, "64-bit integer literals", INT64, holder);
            }
        }
    }

    private static void check(GLSLElementImpl site, String feature, List<String> extensions, AnnotationHolder holder) {
        if (!GLSLExtensions.anyEnabled(site, extensions)) {
            holder.newAnnotation(HighlightSeverity.ERROR,
                    feature + " requires one of: " + String.join(", ", extensions) + ".").create();
        }
    }

    @Override
    public @NotNull Class<GLSLElementImpl> getElementType() {
        return GLSLElementImpl.class;
    }
}
