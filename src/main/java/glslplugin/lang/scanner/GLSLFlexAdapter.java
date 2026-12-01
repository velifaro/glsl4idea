/*
 *     Copyright 2010 Jean-Paul Balabanian and Yngve Devik Hammersland
 *
 *     This file is part of glsl4idea.
 *
 *     Glsl4idea is free software: you can redistribute it and/or modify
 *     it under the terms of the GNU Lesser General Public License as
 *     published by the Free Software Foundation, either version 3 of
 *     the License, or (at your option) any later version.
 *
 *     Glsl4idea is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *     GNU Lesser General Public License for more details.
 *
 *     You should have received a copy of the GNU General Public License
 *     along with glsl4idea.  If not, see <http://www.gnu.org/licenses/>.
 */

package glslplugin.lang.scanner;

import com.intellij.lexer.LexerBase;
import com.intellij.lexer.LexerPosition;
import com.intellij.psi.tree.IElementType;
import glslplugin.lang.elements.GLSLTokenTypes;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;

/**
 * based on com.intellij.lexer.FlexAdapter
 */
public final class GLSLFlexAdapter extends LexerBase {

    private final GLSLFlexLexer myFlex = new GLSLFlexLexer(null);
    private IElementType myTokenType = null;
    private CharSequence myText;

    private int myEnd;
    private int myState;
    private int myTokenStart;
    private int myTokenEnd;

    @Override
    public synchronized void start(@NotNull final CharSequence buffer, int startOffset, int endOffset, final int initialState) {
        myText = buffer;
        myEnd = endOffset;
        myFlex.reset(myText, startOffset, endOffset, initialState);
        myTokenType = null;
    }

    @Override
    public synchronized int getState() {
        if (myTokenType == null) locateToken();
        return myState;
    }

    @Override
    public synchronized IElementType getTokenType() {
        if (myTokenType == null) locateToken();
        return myTokenType;
    }

    @Override
    public synchronized int getTokenStart() {
        if (myTokenType == null) locateToken();
        return myTokenStart;
    }

    @Override
    public synchronized int getTokenEnd() {
        if (myTokenType == null) locateToken();
        return myTokenEnd;
    }

    @Override
    public synchronized void advance() {
        if (myTokenType == null) locateToken();
        myTokenType = null;
    }

    @NotNull
    @Override
    public synchronized CharSequence getBufferSequence() {
        return myText;
    }

    @Override
    public synchronized int getBufferEnd() {
        return myEnd;
    }

    private static IElementType remapBuiltinType(IElementType tokenType, CharSequence text) {
        if (tokenType != GLSLTokenTypes.IDENTIFIER || text == null) {
            return tokenType;
        }
        final IElementType builtinType = GLSLTokenTypes.getBuiltinTypeToken(text.toString());
        return builtinType != null ? builtinType : tokenType;
    }

    private void locateToken() {
        if (myTokenType != null) return;
        try {
            myState = myFlex.yystate();
            myTokenType = remapBuiltinType(myFlex.advance(), myFlex.yytext());
            myTokenStart = myFlex.getTokenStart();
            myTokenEnd = myFlex.getTokenEnd();

            if (myTokenType == GLSLTokenTypes.UNKNOWN && myText.charAt(myTokenStart) == '$') {
                int end = scanBuildMacroEnd(myTokenEnd);
                if (end > myTokenEnd) {
                    myTokenType = GLSLTokenTypes.IDENTIFIER;
                    myTokenEnd = end;
                    myFlex.reset(myText, end, myEnd, myFlex.yystate());
                }
            }
        }
        catch (IOException e) { /*Can't happen*/ }
        catch (Error e) {
            // add lexer class name to the error
            final Error error = new Error(myFlex.getClass().getName() + ": " + e.getMessage());
            error.setStackTrace(e.getStackTrace());
            throw error;
        }
    }

    private int scanBuildMacroEnd(int start) {
        if (start >= myEnd || !isIdentifierStart(myText.charAt(start))) return start;

        int end = start + 1;
        while (end < myEnd) {
            char ch = myText.charAt(end);
            if (!isIdentifierStart(ch) && (ch < '0' || ch > '9')) break;
            end++;
        }
        return end;
    }

    private static boolean isIdentifierStart(char ch) {
        return ch == '_' || ch >= 'A' && ch <= 'Z' || ch >= 'a' && ch <= 'z';
    }

    @NotNull
    @Override
    public synchronized LexerPosition getCurrentPosition() {
        return super.getCurrentPosition();
    }

    @Override
    public synchronized void restore(@NotNull LexerPosition position) {
        super.restore(position);
    }
}
