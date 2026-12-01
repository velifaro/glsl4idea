package glslplugin.lang;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction;
import com.intellij.ide.util.EditSourceUtil;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.application.PathMacros;
import com.intellij.openapi.util.JDOMUtil;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiReference;
import com.intellij.psi.ResolveState;
import com.intellij.psi.scope.PsiScopeProcessor;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.xmlb.XmlSerializer;
import glslplugin.LightGLSLTestCase;
import glslplugin.lang.GLSLFileType;
import glslplugin.lang.elements.declarations.GLSLDeclarator;
import glslplugin.lang.elements.expressions.GLSLFunctionOrConstructorCallExpression;
import glslplugin.lang.elements.preprocessor.GLSLIncludeResolver;
import glslplugin.lang.elements.preprocessor.GLSLPreprocessorInclude;
import glslplugin.lang.elements.types.GLSLScalarType;
import glslplugin.lang.parser.GLSLFile;
import glslplugin.settings.GLSLIncludeAliases;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

public class IncludeResolutionTest extends LightGLSLTestCase {

    private void configureProjectShaderFile(String path, String textWithCaret) {
        int caretOffset = textWithCaret.indexOf("<caret>");
        assertTrue(caretOffset >= 0);

        PsiFile file = addShaderFile(path, textWithCaret.replace("<caret>", ""));
        assertNotNull(file.getVirtualFile());
        myFixture.openFileInEditor(file.getVirtualFile());
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset);
    }

    public void testIncludeStringReferenceResolvesToIncludedFile() {
        addShaderFile("shaders/common.glsl", "float includedValue;\n");
        configureProjectShaderFile("shaders/main.glsl", "#include \"common<caret>.glsl\"\n");

        PsiReference reference = myFixture.getReferenceAtCaretPositionWithAssertion();
        PsiElement resolved = reference.resolve();

        assertTrue(resolved instanceof GLSLFile);
        assertEquals("common.glsl", ((GLSLFile) resolved).getName());
    }

    public void testIncludeStringIsGotoDeclarationTarget() {
        addShaderFile("shaders/common.glsl", "float includedValue;\n");
        configureProjectShaderFile("shaders/main.glsl", "#include \"common<caret>.glsl\"\n");

        PsiElement target = GotoDeclarationAction.findTargetElement(
            getProject(),
            myFixture.getEditor(),
            myFixture.getCaretOffset()
        );

        assertTrue("Expected GLSLFile, got " + target, target instanceof GLSLFile);
        assertEquals("common.glsl", ((GLSLFile) target).getName());
    }

    public void testIncludeAliasExpandsPathVariableAndUpdatesCachedResolution() throws Exception {
        Path directory = Files.createTempDirectory("glsl-include-aliases");
        PathMacros macros = PathMacros.getInstance();
        String macro = "GLSL_INCLUDE_ALIASES_TEST";
        GLSLIncludeAliases settings = GLSLIncludeAliases.getInstance(getProject());
        Map<String, String> originalAliases = settings.getAliases();
        String originalMacro = macros.getValue(macro);
        try {
            Path header = Files.createDirectories(directory.resolve("resources/shared")).resolve("vr.glsl");
            Files.writeString(header, "float includedValue;\n");
            var headerFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(header);
            assertNotNull(headerFile);
            macros.setMacro(macro, directory.toString());

            GLSLFile shader = addShaderFile("shaders/aliased.glsl", "#include \"$res$/shared/vr.glsl\"\n");
            GLSLPreprocessorInclude include = findFirstInclude(shader);
            assertNull(include.includedFile());

            String directoryWithMacro = "$" + macro + "$";
            settings.setAliases(Map.of("$res$", directoryWithMacro + "/resources"));
            assertEquals(directory.resolve("resources").toString().replace('\\', '/'),
                    GLSLIncludeResolver.expandAliasDirectory(getProject(), directoryWithMacro + "/resources"));
            PsiFile included = include.includedFile();
            assertNotNull(included);
            assertEquals(headerFile, included.getVirtualFile());

            macros.setMacro(macro, directory.resolve("missing").toString());
            assertNull(include.includedFile());
            macros.setMacro(macro, directory.toString());
            assertNotNull(include.includedFile());

            settings.setAliases(Map.of("res", directoryWithMacro + "/missing"));
            assertNull(include.includedFile());
        } finally {
            settings.setAliases(originalAliases);
            macros.setMacro(macro, originalMacro);
            FileUtil.delete(directory.toFile());
        }
    }

    public void testGotoDeclarationForExternalHeaderFromSavedAlias() throws Exception {
        Path directory = Files.createTempDirectory("glsl-include-header");
        GLSLIncludeAliases settings = GLSLIncludeAliases.getInstance(getProject());
        Map<String, String> originalAliases = settings.getAliases();
        try {
            Path header = Files.createDirectories(directory.resolve("shared")).resolve("vr.h");
            Files.writeString(header, "// shader header\n");
            VfsRootAccess.allowRootAccess(getTestRootDisposable(), directory.toString());
            var state = XmlSerializer.deserialize(
                    JDOMUtil.load(
                            "<component><option name=\"aliases\"><map><entry key=\"res\" value=\""
                                    + directory.toUri().getPath() + "\"/></map></option></component>"),
                    GLSLIncludeAliases.Settings.class);
            settings.loadState(state);
            var saved = XmlSerializer.serialize(settings.getState());
            var entry = saved.getChild("option").getChild("map").getChild("entry");
            assertEquals("$res$", entry.getAttributeValue("key"));
            settings.loadState(XmlSerializer.deserialize(saved, GLSLIncludeAliases.Settings.class));
            configureProjectShaderFile("shaders/external.glsl", "#include \"$res$/shared/vr<caret>.h\"\n");

            PsiElement target = GotoDeclarationAction.findTargetElement(
                    getProject(), myFixture.getEditor(), myFixture.getCaretOffset());
            assertTrue("Expected a header file, got " + target, target instanceof PsiFile);
            assertEquals(header.toRealPath(), ((PsiFile) target).getVirtualFile().toNioPath().toRealPath());
        } finally {
            settings.setAliases(originalAliases);
            FileUtil.delete(directory.toFile());
        }
    }

    public void testGotoDeclarationFromNonGlslHeader() throws Exception {
        Path directory = Files.createTempDirectory("glsl-include-header-navigation");
        GLSLIncludeAliases settings = GLSLIncludeAliases.getInstance(getProject());
        Map<String, String> originalAliases = settings.getAliases();
        try {
            Path header = Files.createDirectories(directory.resolve("shared")).resolve("utils.h");
            Files.writeString(header, "// shader header\n");
            VfsRootAccess.allowRootAccess(getTestRootDisposable(), directory.toString());
            settings.setAliases(Map.of("res", directory.toString()));
            PsiFile source = myFixture.configureByText("gbuffer.h", """
                    #ifndef __cplusplus
                    #include "$res$/shared/ut<caret>ils.h"
                    #endif
                    """);
            assertFalse(source instanceof GLSLFile);

            PsiElement target = GotoDeclarationAction.findTargetElement(
                    getProject(), myFixture.getEditor(), myFixture.getCaretOffset());
            assertTrue("Expected a header file, got " + target, target instanceof PsiFile);
            assertEquals(header.toRealPath(), ((PsiFile) target).getVirtualFile().toNioPath().toRealPath());
        } finally {
            settings.setAliases(originalAliases);
            FileUtil.delete(directory.toFile());
        }
    }

    public void testSharedHeaderDeclarationsAndNavigation() {
        PsiFile header = myFixture.addFileToProject("shared/material.h", """
                #ifndef MATERIAL_H
                #define MATERIAL_H
                #ifdef __cplusplus
                struct material_s { float host_only; };
                #else
                struct material_s { uint16_t albedo; };
                #include "material_functions.h"
                #endif
                #endif
                """);
        PsiFile functions = myFixture.addFileToProject("shared/material_functions.h", """
                #include "material.h"
                #if !defined(__cplusplus)
                float sample_material(uint16_t index);
                #endif
                """);
        assertFalse(header instanceof GLSLFile);
        configureProjectShaderFile("surface.frag", """
                #version 440 core
                #extension GL_NV_shader_buffer_load : enable
                #include "shared/material.h"
                uniform material_<caret>s* materials;
                void main() {
                    float sampled = sample_material(materials[0].albedo);
                }
                """);

        assertHeaderNavigation(header, "material_s { uint16_t");
        String source = myFixture.getFile().getText();
        myFixture.getEditor().getCaretModel().moveToOffset(source.indexOf("sample_material") + 1);
        assertHeaderNavigation(functions, "sample_material");
        myFixture.getEditor().getCaretModel().moveToOffset(source.indexOf("albedo") + 1);
        assertHeaderNavigation(header, "albedo");

        var call = PsiTreeUtil.findChildOfType(myFixture.getFile(),
                GLSLFunctionOrConstructorCallExpression.class);
        assertNotNull(call);
        assertSame(GLSLScalarType.FLOAT, call.getType());
    }

    private void assertHeaderNavigation(PsiFile header, String declarationText) {
        PsiElement target = GotoDeclarationAction.findTargetElement(
                getProject(), myFixture.getEditor(), myFixture.getCaretOffset());
        assertNotNull("Missing target for " + declarationText, target);
        PsiElement navigation = target.getNavigationElement();
        assertSame(header, navigation.getContainingFile());
        int offset = header.getViewProvider().getContents().toString().indexOf(declarationText);
        assertTrue(offset >= 0);
        assertEquals(offset, navigation.getTextOffset());
        var descriptor = EditSourceUtil.getDescriptor(target);
        assertInstanceOf(descriptor, OpenFileDescriptor.class);
        assertEquals(header.getVirtualFile(), ((OpenFileDescriptor) descriptor).getFile());
        assertEquals(offset, ((OpenFileDescriptor) descriptor).getOffset());
    }

    public void testSharedHeaderWithEmptyMacroExpansions() {
        PsiFile header = myFixture.addFileToProject("shared/macros.h", """
                #ifndef __cplusplus
                #define ARG(x) x
                #define EMPTY_MARKER
                #define EMPTY_FUNCTION()
                #define ALIAS ARG() EMPTY_MARKER EMPTY_FUNCTION()
                struct material_s { float weight; };
                #endif
                """);
        configureProjectShaderFile("surface.frag", """
                #include "shared/macros.h"
                uniform material_<caret>s material;
                """);

        assertHeaderNavigation(header, "material_s");
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR));
    }

    public void testTopLevelDeclarationMacroFromSharedHeader() {
        myFixture.addFileToProject("shared/std140.h", """
                #define ALIGN_STD140_STRUCT
                #define F32_MAT4 mat4
                #define STD140S(type, name) type name
                """);
        myFixture.addFileToProject("shared/vr.h", """
                #define VR_MULTIVIEW_DECL_UBO(type, name) type name
                #define VR_MULTIVIEW_UNIFORM_NAME(name) name
                """);
        PsiFile header = myFixture.addFileToProject("brushes/brushes_ubos.h", """
                #ifndef BRUSHES_BRUSH_UBO_H
                #define BRUSHES_BRUSH_UBO_H
                #ifdef __cplusplus
                #include "swgl/std140_types.hpp"
                #else
                #include "../shared/std140.h"
                #include "../shared/vr.h"
                #endif
                struct ALIGN_STD140_STRUCT brushes_ubo_s {
                    STD140S(F32_MAT4, relative_to_eye_view_proj_mat);
                };
                #define MULTIVIEW_BRUSHES_UBO(binding_slot, name) layout(std140, binding = binding_slot) uniform BrushPerFrameDataUBO { VR_MULTIVIEW_DECL_UBO(brushes_ubo_s, VR_MULTIVIEW_UNIFORM_NAME(name)); };
                #endif
                """);
        configureProjectShaderFile("surface.frag", """
                #version 440 core
                #include "brushes/brushes_ubos.h"
                MULTIVIEW_BRUS<caret>HES_UBO(0, constants)
                void main() {}
                """);

        assertHeaderNavigation(header, "MULTIVIEW_BRUSHES_UBO");
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR));
    }

    public void testGotoMacroInsideSharedHeaderDefine() throws Exception {
        Path directory = Files.createTempDirectory("glsl-include-macro-navigation");
        GLSLIncludeAliases settings = GLSLIncludeAliases.getInstance(getProject());
        Map<String, String> originalAliases = settings.getAliases();
        try {
            Path header = Files.createDirectories(directory.resolve("shared")).resolve("vr.h");
            Files.writeString(header, """
                    #ifdef __cplusplus
                    namespace st {}
                    #else
                    #define VR_MULTIVIEW_UNIFORM_NAME(name) MULTIVIEW_##name
                    #define VR_MULTIVIEW_DECL_UBO(type, name) type name[$VR_VIEW_COUNT]
                    #endif
                    """);
            VfsRootAccess.allowRootAccess(getTestRootDisposable(), directory.toString());
            var targetFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(header);
            assertNotNull(targetFile);
            PsiFile targetHeader = PsiManager.getInstance(getProject()).findFile(targetFile);
            assertNotNull(targetHeader);
            settings.setAliases(Map.of("$res$", directory.toString()));

            PsiFile source = myFixture.configureByText("brushes_ubos.h", """
                    #ifndef __cplusplus
                    #include "$res$/shared/vr.h"
                    #endif
                    #define MULTIVIEW_BRUSHES_UBO(binding_slot, name) \\
                        layout(std140, binding = binding_slot) uniform BrushPerFrameDataUBO { \\
                            VR_MULTIVIEW_DECL_<caret>UBO(brushes_ubo_s, VR_MULTIVIEW_UNIFORM_NAME(name)); \\
                        };
                    """);
            assertFalse(source instanceof GLSLFile);
            assertHeaderNavigation(targetHeader, "VR_MULTIVIEW_DECL_UBO");
            int nestedOffset = source.getText().indexOf("VR_MULTIVIEW_UNIFORM_NAME");
            myFixture.getEditor().getCaretModel().moveToOffset(nestedOffset + 1);
            assertHeaderNavigation(targetHeader, "VR_MULTIVIEW_UNIFORM_NAME");
        } finally {
            settings.setAliases(originalAliases);
            FileUtil.delete(directory.toFile());
        }
    }

    public void testUndefinedTopLevelCallStillReportsAnError() {
        myFixture.configureByText(GLSLFileType.INSTANCE, """
                ordinary_call(0, constants);
                void main() {}
                """);

        var errors = myFixture.doHighlighting(HighlightSeverity.ERROR);
        assertEquals(errors.toString(), 1, errors.size());
        assertEquals("Only macro invocations are allowed at file scope.", errors.get(0).getDescription());
    }

    public void testCyclicIncludesDoNotReenterFilesDuringDeclarationWalk() {
        GLSLFile a = addShaderFile("shaders/a.glsl", "#include \"b.glsl\"\nfloat a;\n");
        GLSLFile b = addShaderFile("shaders/b.glsl", "#include \"a.glsl\"\nfloat b;\n");

        GLSLPreprocessorInclude include = findFirstInclude(a);
        assertSame(b, include.includedFile());

        DeclarationCountingProcessor processor = new DeclarationCountingProcessor();
        assertTrue(a.processDeclarations(processor, ResolveState.initial(), null, a));

        assertEquals(1, processor.count("a"));
        assertEquals(1, processor.count("b"));
    }

    private GLSLFile addShaderFile(String path, String text) {
        PsiFile psiFile = myFixture.addFileToProject(path, text);
        assertTrue(psiFile instanceof GLSLFile);
        GLSLFile file = (GLSLFile) psiFile;
        file.isBuiltinFile = true;
        return file;
    }

    private static GLSLPreprocessorInclude findFirstInclude(GLSLFile file) {
        for (PsiElement child = file.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof GLSLPreprocessorInclude include) {
                return include;
            }
        }
        fail("Expected an include directive");
        return null;
    }

    private static final class DeclarationCountingProcessor implements PsiScopeProcessor {
        private final Map<String, Integer> counts = new HashMap<>();

        @Override
        public boolean execute(@NotNull PsiElement element, @NotNull ResolveState state) {
            if (element instanceof GLSLDeclarator declarator) {
                String name = declarator.getName();
                if (name != null) {
                    counts.merge(name, 1, Integer::sum);
                }
            }
            return true;
        }

        int count(String name) {
            return counts.getOrDefault(name, 0);
        }
    }
}
