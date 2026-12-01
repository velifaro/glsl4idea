package glslplugin.lang.elements.preprocessor;

import com.intellij.openapi.progress.ProgressManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiFileFactory;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import glslplugin.lang.GLSLFileType;
import glslplugin.lang.elements.GLSLTokenTypes;
import glslplugin.lang.parser.GLSLFile;
import glslplugin.lang.scanner.GLSLFlexAdapter;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayDeque;
import java.util.Deque;

public final class GLSLSharedHeader {
    private GLSLSharedHeader() {}

    public static @NotNull GLSLFile parse(@NotNull PsiFile header) {
        return CachedValuesManager.getCachedValue(header, () -> {
            String text = shaderSource(header.getViewProvider().getContents());
            GLSLFile parsed = (GLSLFile) PsiFileFactory.getInstance(header.getProject())
                    .createFileFromText(header.getName(), GLSLFileType.INSTANCE, text);
            parsed.setSharedHeader(header);
            return CachedValueProvider.Result.create(parsed, header);
        });
    }

    /**
     * Ignore branches that require __cplusplus, retaining offsets for navigation back to the header.
     * Other conditions are left to the existing GLSL preprocessor.
     */
    private static String shaderSource(CharSequence source) {
        StringBuilder text = new StringBuilder(source);
        GLSLFlexAdapter lexer = new GLSLFlexAdapter();
        lexer.start(source);
        Deque<Conditional> conditions = new ArrayDeque<>();
        boolean active = true;
        while (lexer.getTokenType() != null) {
            ProgressManager.checkCanceled();
            if (lexer.getTokenType() != GLSLTokenTypes.PREPROCESSOR_BEGIN) {
                if (!active) mask(text, lexer.getTokenStart(), lexer.getTokenEnd());
                lexer.advance();
                continue;
            }

            int start = lexer.getTokenStart();
            lexer.advance();
            skipTrivia(lexer);
            IElementType directive = lexer.getTokenType();
            if (directive == null || directive == GLSLTokenTypes.PREPROCESSOR_END) {
                if (!active) mask(text, start, directive == null ? source.length() : lexer.getTokenStart());
                continue;
            }
            lexer.advance();
            StringBuilder argument = new StringBuilder();
            while (lexer.getTokenType() != null && lexer.getTokenType() != GLSLTokenTypes.PREPROCESSOR_END) {
                if (!isTrivia(lexer.getTokenType())) argument.append(lexer.getTokenSequence());
                lexer.advance();
            }
            int end = lexer.getTokenType() == null ? source.length() : lexer.getTokenStart();

            if (directive == GLSLTokenTypes.PREPROCESSOR_IF || directive == GLSLTokenTypes.PREPROCESSOR_IFDEF
                    || directive == GLSLTokenTypes.PREPROCESSOR_IFNDEF) {
                Boolean selected = shaderCondition(directive, argument.toString());
                conditions.push(new Conditional(active, Boolean.TRUE.equals(selected)));
                active &= !Boolean.FALSE.equals(selected);
            } else if (directive == GLSLTokenTypes.PREPROCESSOR_ELSE || directive == GLSLTokenTypes.PREPROCESSOR_ELIF) {
                if (!conditions.isEmpty()) {
                    Conditional condition = conditions.peek();
                    Boolean selected = directive == GLSLTokenTypes.PREPROCESSOR_ELSE
                            ? Boolean.TRUE : shaderCondition(directive, argument.toString());
                    active = condition.parentActive && !condition.branchSelected && !Boolean.FALSE.equals(selected);
                    condition.branchSelected |= Boolean.TRUE.equals(selected);
                }
            } else if (directive == GLSLTokenTypes.PREPROCESSOR_ENDIF) {
                if (!conditions.isEmpty()) active = conditions.pop().parentActive;
            } else if (!active) {
                mask(text, start, end);
            }
        }
        return text.toString();
    }

    private static Boolean shaderCondition(IElementType directive, String expression) {
        if (directive == GLSLTokenTypes.PREPROCESSOR_IFDEF) {
            return "__cplusplus".equals(expression) ? Boolean.FALSE : null;
        }
        if (directive == GLSLTokenTypes.PREPROCESSOR_IFNDEF) {
            return "__cplusplus".equals(expression) ? Boolean.TRUE : null;
        }
        return switch (expression) {
            case "defined(__cplusplus)", "defined__cplusplus", "__cplusplus" -> Boolean.FALSE;
            case "!defined(__cplusplus)", "!defined__cplusplus", "!__cplusplus" -> Boolean.TRUE;
            default -> null;
        };
    }

    private static void skipTrivia(GLSLFlexAdapter lexer) {
        while (isTrivia(lexer.getTokenType())) lexer.advance();
    }

    private static boolean isTrivia(IElementType token) {
        return token == TokenType.WHITE_SPACE || token != null && GLSLTokenTypes.COMMENTS.contains(token);
    }

    private static void mask(StringBuilder text, int start, int end) {
        for (int i = start; i < end; i++) {
            char ch = text.charAt(i);
            if (ch != '\r' && ch != '\n') text.setCharAt(i, ' ');
        }
    }

    private static final class Conditional {
        final boolean parentActive;
        boolean branchSelected;

        Conditional(boolean parentActive, boolean branchSelected) {
            this.parentActive = parentActive;
            this.branchSelected = branchSelected;
        }
    }
}
