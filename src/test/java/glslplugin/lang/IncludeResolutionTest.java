package glslplugin.lang;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction;
import com.intellij.openapi.application.PathMacros;
import com.intellij.openapi.util.JDOMUtil;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiReference;
import com.intellij.psi.ResolveState;
import com.intellij.psi.scope.PsiScopeProcessor;
import com.intellij.util.xmlb.XmlSerializer;
import glslplugin.LightGLSLTestCase;
import glslplugin.lang.GLSLFileType;
import glslplugin.lang.elements.declarations.GLSLDeclarator;
import glslplugin.lang.elements.preprocessor.GLSLIncludeResolver;
import glslplugin.lang.elements.preprocessor.GLSLPreprocessorInclude;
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
