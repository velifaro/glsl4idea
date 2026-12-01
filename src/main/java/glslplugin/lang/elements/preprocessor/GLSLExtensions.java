package glslplugin.lang.elements.preprocessor;

import com.intellij.psi.PsiElement;
import glslplugin.lang.elements.GLSLTokenTypes;
import glslplugin.lang.parser.GLSLFile;
import glslplugin.util.TreeIterator;
import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.regex.Pattern;

/** Extension settings at a source position, including directives from earlier includes. */
public final class GLSLExtensions {
    private static final Pattern DIRECTIVE = Pattern.compile(
            "\\h*([A-Za-z_][A-Za-z0-9_]*)\\h*:\\h*(enable|require|warn|disable)\\b");

    private GLSLExtensions() {}

    public static boolean anyEnabled(@NotNull PsiElement site, @NotNull Collection<String> extensions) {
        Set<PsiElement> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        visited.add(site.getContainingFile());
        return findEnabled(site, new HashSet<>(extensions), visited);
    }

    private static boolean findEnabled(PsiElement site, Set<String> undecided, Set<PsiElement> visited) {
        GLSLPreprocessorDirective directive = TreeIterator.previous(site, GLSLPreprocessorDirective.class);
        while (directive != null && !undecided.isEmpty()) {
            if (directive.getNode().getElementType() == GLSLTokenTypes.PREPROCESSOR_EXTENSION) {
                PsiElement raw = directive.findChildByType(GLSLTokenTypes.PREPROCESSOR_RAW);
                if (raw != null) {
                    var matcher = DIRECTIVE.matcher(raw.getText());
                    if (matcher.lookingAt()) {
                        String extension = matcher.group(1);
                        String behavior = matcher.group(2);
                        if ("all".equals(extension)) {
                            if ("warn".equals(behavior)) return true;
                            if ("disable".equals(behavior)) undecided.clear();
                        } else if (undecided.remove(extension) && !"disable".equals(behavior)) {
                            return true;
                        }
                    }
                }
            } else if (directive instanceof GLSLPreprocessorInclude include) {
                GLSLFile file = include.includedGLSLFile();
                if (file != null && visited.add(file) && findEnabled(file, undecided, visited)) return true;
            }
            directive = TreeIterator.previous(directive, GLSLPreprocessorDirective.class);
        }
        return false;
    }
}
