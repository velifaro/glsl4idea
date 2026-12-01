package glslplugin.lang;

import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.psi.PsiElement;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.util.PsiTreeUtil;
import glslplugin.LightGLSLTestCase;
import glslplugin.lang.elements.GLSLTokenTypes;
import glslplugin.lang.elements.declarations.GLSLDeclarator;
import glslplugin.lang.elements.expressions.GLSLBinaryOperatorExpression;
import glslplugin.lang.elements.expressions.GLSLFieldSelectionExpression;
import glslplugin.lang.elements.expressions.GLSLSubscriptExpression;
import glslplugin.lang.elements.types.GLSLMatrixType;
import glslplugin.lang.elements.types.GLSLPointerType;
import glslplugin.lang.elements.types.GLSLScalarType;
import glslplugin.lang.elements.types.GLSLType;
import glslplugin.lang.elements.types.GLSLTypes;
import glslplugin.lang.elements.types.GLSLVectorType;
import glslplugin.lang.parser.GLSLFile;

import java.util.HashMap;
import java.util.Map;

public class ExtendedTypeSupportTest extends LightGLSLTestCase {

    private static final class TypeCase {
        final String typeName;
        final IElementType tokenType;
        final GLSLType expectedType;
        final String variableName;

        private TypeCase(String typeName, IElementType tokenType, GLSLType expectedType, String variableName) {
            this.typeName = typeName;
            this.tokenType = tokenType;
            this.expectedType = expectedType;
            this.variableName = variableName;
        }
    }

    public void testExplicitArithmeticTypeAliasesInConstructorsAndAssignments() {
        myFixture.addFileToProject("extensions.glsl",
                "#extension GL_EXT_shader_explicit_arithmetic_types : require\n");
        myFixture.configureByText("explicit.frag", """
                #version 450
                #include "extensions.glsl"

                void main() {
                    f32vec2 ndc_xy = vec2(0.0);
                    float32_t opaque_depth_f = 0.5;
                    vec4 position = vec4(ndc_xy, opaque_depth_f, 1.0);
                    f32vec4 same_position = position;
                    i32vec2 signed_pair = ivec2(1);
                    uvec2 unsigned_pair = u32vec2(signed_pair);
                    f32mat2x3 transform = mat2x3(1.0);
                    dmat2 transform64 = f64mat2(1.0);
                    f16mat2x3 transform16 = f16mat2x3(transform);
                    f16vec3 column = transform16[0];
                }
                """);

        var errors = myFixture.doHighlighting(HighlightSeverity.ERROR);
        assertEmpty(errors);
        assertSame(GLSLScalarType.FLOAT, GLSLTypes.getTypeFromName("float32_t"));
        assertSame(GLSLScalarType.DOUBLE, GLSLTypes.getTypeFromName("float64_t"));
        assertSame(GLSLScalarType.INT, GLSLTypes.getTypeFromName("int32_t"));
        assertSame(GLSLScalarType.UINT, GLSLTypes.getTypeFromName("uint32_t"));
        assertSame(GLSLMatrixType.getType(GLSLScalarType.FLOAT16, 2, 3), GLSLTypes.getTypeFromName("f16mat2x3"));
    }

    public void testBufferPointerDeclarationWithSharedHeader() {
        var header = myFixture.addFileToProject("material.h", """
                #ifndef __cplusplus
                struct material_s { uint16_t albedo; uint16_t bump; };
                #endif
                """);
        assertFalse(header instanceof GLSLFile);
        myFixture.configureByText("material.frag", """
                #version 440 core
                #extension GL_NV_gpu_shader5 : enable
                #extension GL_ARB_conservative_depth : enable
                #extension GL_NV_shader_buffer_load : enable
                #extension GL_NV_bindless_texture : enable
                #extension GL_ARB_gpu_shader_fp64 : enable
                #include "material.h"
                uniform material_s* materials;
                """);

        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR));
        var declaration = PsiTreeUtil.findChildOfType(myFixture.getFile(), GLSLDeclarator.class);
        assertNotNull(declaration);
        assertEquals("materials", declaration.getVariableName());
        assertInstanceOf(declaration.getType(), GLSLPointerType.class);
        assertEquals("material_s*", declaration.getType().getTypename());
    }

    public void testBufferPointerSubscriptAndMultiplication() {
        myFixture.configureByText("pointer.frag", """
                #version 440 core
                #extension GL_NV_shader_buffer_load : enable
                struct material_s { float weight; };
                uniform material_s *materials;
                void main() {
                    float weight = materials[42].weight;
                    weight * weight;
                }
                """);

        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR));
        var subscript = PsiTreeUtil.findChildOfType(myFixture.getFile(), GLSLSubscriptExpression.class);
        assertNotNull(subscript);
        assertEquals("material_s", subscript.getType().getTypename());
    }

    public void testBufferPointerArithmeticAndMacroFieldSelectionRequireExtension() {
        myFixture.addFileToProject("extensions.glsl", "#extension GL_NV_shader_buffer_load : require\n");
        myFixture.addFileToProject("material.h", """
                #ifndef __cplusplus
                struct material_s { uint16_t albedo; };
                #endif
                """);
        String shader = """
                #version 440 core
                #extension GL_NV_gpu_shader5 : enable
                #include "material.h"
                %s
                in VertexData { flat uint material_idx; } fs_in;
                uniform material_s* materials;
                void main() {
                    material_s* mptr = materials + fs_in.material_idx;
                    #define MATERIAL mptr
                    uint16_t albedo = MATERIAL->albedo;
                }
                """;

        myFixture.configureByText("pointer-enabled.frag", shader.formatted("#include \"extensions.glsl\""));
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR));
        var selections = PsiTreeUtil.findChildrenOfType(myFixture.getFile(), GLSLFieldSelectionExpression.class);
        var arrow = selections.stream().filter(GLSLFieldSelectionExpression::isPointerSelection).findFirst().orElseThrow();
        assertSame(GLSLScalarType.UINT16, arrow.getType());
        assertNotNull(arrow.getReference());
        assertEquals("albedo", arrow.getReference().resolve().getVariableName());

        for (String extension : new String[]{"", "#include \"extensions.glsl\"\n#extension GL_NV_shader_buffer_load : disable"}) {
            myFixture.configureByText("pointer-disabled.frag", shader.formatted(extension));
            var errors = myFixture.doHighlighting(HighlightSeverity.ERROR);
            assertEquals(4L, errors.stream()
                    .filter(error -> "Buffer pointers require GL_NV_shader_buffer_load.".equals(error.getDescription()))
                    .count());
        }
    }

    public void testExplicitArithmeticTypeAvailabilityFollowsExtensionDirectives() {
        myFixture.addFileToProject("explicit_types.glsl",
                "#extension GL_EXT_shader_explicit_arithmetic_types_float32 : require\n");
        myFixture.configureByText("type-availability.frag", """
                #version 450 core
                f32vec3 rejected;
                #include "explicit_types.glsl"
                f32vec3 accepted = f32vec3(1.0);
                i32vec3 wrong_family;
                #extension GL_EXT_shader_explicit_arithmetic_types_float32 : disable
                f32vec3 disabled = f32vec3(1.0);
                #extension GL_NV_gpu_shader5 : enable
                f32vec3 nvidia = f32vec3(1.0);
                #extension all : disable
                f32vec3 reset;
                vec3 core_type = vec3(1.0);
                """);

        var errors = myFixture.doHighlighting(HighlightSeverity.ERROR);
        assertEquals(errors.toString(), 5, errors.size());
        assertEquals(4L, errors.stream().filter(error -> error.getDescription().startsWith("'f32vec3' requires")).count());
        assertEquals(1L, errors.stream().filter(error -> error.getDescription().startsWith("'i32vec3' requires")).count());
    }

    public void testExtensionOnlyLiteralAndFlowAttribute() {
        String shader = """
                #version 450 core
                %s
                void main() {
                    [[flatten]] if (1ul == 1ul) {}
                }
                """;
        myFixture.configureByText("features-disabled.frag", shader.formatted(""));
        var errors = myFixture.doHighlighting(HighlightSeverity.ERROR);
        assertEquals(errors.toString(), 3, errors.size());
        assertEquals(2L, errors.stream().filter(error -> error.getDescription().startsWith("64-bit integer literals require")).count());
        assertEquals(1L, errors.stream().filter(error -> error.getDescription().startsWith("Control-flow attributes require")).count());

        myFixture.configureByText("features-enabled.frag", shader.formatted("""
                #extension GL_ARB_gpu_shader_int64 : enable
                #extension GL_EXT_control_flow_attributes : require
                """));
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR));
    }

    public void testBitwiseOperatorsConvertSignedAndUnsignedIntegers() {
        myFixture.configureByText("bitwise.frag", """
                #version 440 core
                #extension GL_NV_shader_buffer_load : enable
                #extension GL_NV_gpu_shader5 : enable
                struct material_s { uint packed_normal_opacity_BRDFindex; };
                uniform material_s* mptr;
                #define MATERIAL mptr
                void main() {
                    const uint16_t normal_handle = uint16_t(MATERIAL->packed_normal_opacity_BRDFindex & 0xFFFF);
                    uvec3 masked = ivec3(1) | 2u;
                    uvec3 flags = uvec3(3u) ^ ivec3(1);
                    uvec2 invalid = uvec2(1u) & ivec3(1);
                }
                """);

        var errors = myFixture.doHighlighting(HighlightSeverity.ERROR);
        assertEquals(errors.toString(), 1, errors.size());
        assertTrue(errors.get(0).getDescription().contains("'uvec2' and 'ivec3'"));

        var operations = PsiTreeUtil.findChildrenOfType(myFixture.getFile(), GLSLBinaryOperatorExpression.class);
        var mask = operations.stream().filter(operation -> operation.getText().contains("0xFFFF")).findFirst().orElseThrow();
        assertSame(GLSLScalarType.UINT, mask.getType());
        assertSame(GLSLVectorType.getType(GLSLScalarType.UINT, 3),
                operations.stream().filter(operation -> operation.getText().contains(" | ")).findFirst().orElseThrow().getType());
    }

    public void testExtendedBuiltinTypesAreLexedAndResolved() {
        final TypeCase[] cases = new TypeCase[]{
                new TypeCase("int8_t", GLSLTokenTypes.INT8_TYPE, GLSLScalarType.INT8, "s8"),
                new TypeCase("i8vec2", GLSLTokenTypes.I8VEC2_TYPE, GLSLVectorType.getType(GLSLScalarType.INT8, 2), "v8_2"),
                new TypeCase("i8vec3", GLSLTokenTypes.I8VEC3_TYPE, GLSLVectorType.getType(GLSLScalarType.INT8, 3), "v8_3"),
                new TypeCase("i8vec4", GLSLTokenTypes.I8VEC4_TYPE, GLSLVectorType.getType(GLSLScalarType.INT8, 4), "v8_4"),
                new TypeCase("int16_t", GLSLTokenTypes.INT16_TYPE, GLSLScalarType.INT16, "s16"),
                new TypeCase("i16vec2", GLSLTokenTypes.I16VEC2_TYPE, GLSLVectorType.getType(GLSLScalarType.INT16, 2), "v16_2"),
                new TypeCase("i16vec3", GLSLTokenTypes.I16VEC3_TYPE, GLSLVectorType.getType(GLSLScalarType.INT16, 3), "v16_3"),
                new TypeCase("i16vec4", GLSLTokenTypes.I16VEC4_TYPE, GLSLVectorType.getType(GLSLScalarType.INT16, 4), "v16_4"),
                new TypeCase("int64_t", GLSLTokenTypes.INT64_TYPE, GLSLScalarType.INT64, "s64"),
                new TypeCase("i64vec2", GLSLTokenTypes.I64VEC2_TYPE, GLSLVectorType.getType(GLSLScalarType.INT64, 2), "v64_2"),
                new TypeCase("i64vec3", GLSLTokenTypes.I64VEC3_TYPE, GLSLVectorType.getType(GLSLScalarType.INT64, 3), "v64_3"),
                new TypeCase("i64vec4", GLSLTokenTypes.I64VEC4_TYPE, GLSLVectorType.getType(GLSLScalarType.INT64, 4), "v64_4"),
                new TypeCase("uint8_t", GLSLTokenTypes.UINT8_TYPE, GLSLScalarType.UINT8, "us8"),
                new TypeCase("u8vec2", GLSLTokenTypes.U8VEC2_TYPE, GLSLVectorType.getType(GLSLScalarType.UINT8, 2), "uv8_2"),
                new TypeCase("u8vec3", GLSLTokenTypes.U8VEC3_TYPE, GLSLVectorType.getType(GLSLScalarType.UINT8, 3), "uv8_3"),
                new TypeCase("u8vec4", GLSLTokenTypes.U8VEC4_TYPE, GLSLVectorType.getType(GLSLScalarType.UINT8, 4), "uv8_4"),
                new TypeCase("uint16_t", GLSLTokenTypes.UINT16_TYPE, GLSLScalarType.UINT16, "us16"),
                new TypeCase("u16vec2", GLSLTokenTypes.U16VEC2_TYPE, GLSLVectorType.getType(GLSLScalarType.UINT16, 2), "uv16_2"),
                new TypeCase("u16vec3", GLSLTokenTypes.U16VEC3_TYPE, GLSLVectorType.getType(GLSLScalarType.UINT16, 3), "uv16_3"),
                new TypeCase("u16vec4", GLSLTokenTypes.U16VEC4_TYPE, GLSLVectorType.getType(GLSLScalarType.UINT16, 4), "uv16_4"),
                new TypeCase("uint64_t", GLSLTokenTypes.UINT64_TYPE, GLSLScalarType.UINT64, "us64"),
                new TypeCase("u64vec2", GLSLTokenTypes.U64VEC2_TYPE, GLSLVectorType.getType(GLSLScalarType.UINT64, 2), "uv64_2"),
                new TypeCase("u64vec3", GLSLTokenTypes.U64VEC3_TYPE, GLSLVectorType.getType(GLSLScalarType.UINT64, 3), "uv64_3"),
                new TypeCase("u64vec4", GLSLTokenTypes.U64VEC4_TYPE, GLSLVectorType.getType(GLSLScalarType.UINT64, 4), "uv64_4"),
                new TypeCase("float16_t", GLSLTokenTypes.FLOAT16_TYPE, GLSLScalarType.FLOAT16, "h"),
                new TypeCase("f16vec2", GLSLTokenTypes.F16VEC2_TYPE, GLSLVectorType.getType(GLSLScalarType.FLOAT16, 2), "hv2"),
                new TypeCase("f16vec3", GLSLTokenTypes.F16VEC3_TYPE, GLSLVectorType.getType(GLSLScalarType.FLOAT16, 3), "hv3"),
                new TypeCase("f16vec4", GLSLTokenTypes.F16VEC4_TYPE, GLSLVectorType.getType(GLSLScalarType.FLOAT16, 4), "hv4"),
        };

        final StringBuilder shader = new StringBuilder();
        for (TypeCase testCase : cases) {
            shader.append(testCase.typeName).append(' ').append(testCase.variableName).append(";\n");
        }

        myFixture.configureByText(GLSLFileType.INSTANCE, shader.toString());

        final String documentText = myFixture.getFile().getText();
        final Map<String, GLSLDeclarator> declaratorsByName = new HashMap<>();
        for (GLSLDeclarator declarator : PsiTreeUtil.findChildrenOfType(myFixture.getFile(), GLSLDeclarator.class)) {
            declaratorsByName.put(declarator.getVariableName(), declarator);
        }

        for (TypeCase testCase : cases) {
            assertSame(testCase.expectedType, GLSLTypes.getTypeFromName(testCase.typeName));

            final int tokenOffset = documentText.indexOf(testCase.typeName);
            assertTrue("Missing token text for " + testCase.typeName, tokenOffset >= 0);
            final PsiElement tokenElement = myFixture.getFile().findElementAt(tokenOffset);
            assertNotNull(tokenElement);
            assertEquals(testCase.tokenType, tokenElement.getNode().getElementType());

            final GLSLDeclarator declarator = declaratorsByName.get(testCase.variableName);
            assertNotNull("Missing declarator for " + testCase.variableName, declarator);
            assertSame(testCase.expectedType, declarator.getType());
        }
    }
}
