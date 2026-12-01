package glslplugin.lang.elements.preprocessor;

import com.intellij.application.options.PathMacrosImpl;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.ResolveState;
import com.intellij.psi.scope.PsiScopeProcessor;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import glslplugin.cmake.GLSLCMakeIncludeDirectories;
import glslplugin.lang.elements.GLSLElement;
import glslplugin.lang.elements.GLSLTokenTypes;
import glslplugin.lang.parser.GLSLFile;
import glslplugin.settings.GLSLIncludeAliases;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * When the directive is in the top-level and contains a string literal (surrounded by whatever),
 * and that string can be evaluated to a valid file, it can be navigated to.
 * Declarations come from GLSL files and the shader side of shared .h headers.
 * <p>
 * Preprocessor redefinitions can't be included in this way.
 * Syntactical correctness of the file inclusion is not checked.
 */
public class GLSLPreprocessorInclude extends GLSLPreprocessorDirective {
    public GLSLPreprocessorInclude(@NotNull ASTNode astNode) {
        super(astNode);
    }

    /** @return the included file of any type (used for navigation) */
    public @Nullable PsiFile includedFile() {
        return CachedValuesManager.getCachedValue(this, () -> CachedValueProvider.Result.create(
                resolveIncludedFile(),
                this,
                PsiModificationTracker.MODIFICATION_COUNT,
                VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS,
                ProjectRootManager.getInstance(getProject()),
                GLSLCMakeIncludeDirectories.getInstance(getProject()).getModificationTracker(),
                GLSLIncludeAliases.getInstance(getProject()),
                PathMacrosImpl.getInstanceEx()
        ));
    }

    /** @return the GLSL view of the included file for declarations and macros */
    public @Nullable GLSLFile includedGLSLFile() {
        PsiFile included = includedFile();
        if (included instanceof GLSLFile glslFile) return glslFile;
        return included != null && included.getName().endsWith(".h") ? GLSLSharedHeader.parse(included) : null;
    }

    private @Nullable PsiFile resolveIncludedFile() {
        final String pathStringRaw = GLSLElement.text(this.<PsiElement>findChildByType(GLSLTokenTypes.PREPROCESSOR_STRING));
        final String pathString = pathStringRaw == null
                || !pathStringRaw.startsWith("\"")
                || !pathStringRaw.endsWith("\"")
                || pathStringRaw.length() <= 2
                ? null : pathStringRaw.substring(1, pathStringRaw.length() - 1);
        if (pathString == null) {
            return null;
        }

        PsiFile thisFile = this.getContainingFile();
        while (thisFile.getOriginalFile() != thisFile) {
            thisFile = thisFile.getOriginalFile();
        }
        final VirtualFile thisVirtualFile = thisFile.getVirtualFile();
        if (thisVirtualFile == null) {
            return null;
        }

        final VirtualFile included = GLSLIncludeResolver.resolve(getProject(), thisVirtualFile, pathString);
        if (included == null || !included.isValid()) {
            return null;
        }
        return getManager().findFile(included);
    }

    @Override
    public boolean processDeclarations(
            @NotNull PsiScopeProcessor processor,
            @NotNull ResolveState state,
            PsiElement lastParent,
            @NotNull PsiElement place
    ) {
        final GLSLFile glslFile = includedGLSLFile();
        if (glslFile == null) return true;

        return glslFile.processDeclarations(processor, state, lastParent, place);
    }
}