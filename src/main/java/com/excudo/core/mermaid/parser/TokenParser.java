package com.excudo.core.mermaid.parser;

import java.util.List;

/** A parser over a list of tokens: where it is, and the steps every grammar takes from there. */
public abstract class TokenParser {

    protected final List<Token> tokens;
    protected int pos;

    protected TokenParser(List<Token> tokens) {
        this.tokens = tokens;
    }

    /** The failure this grammar reports for {@code message}. */
    protected abstract RuntimeException error(String message);

    protected Token peek() {
        return tokens.get(pos);
    }

    /** The token {@code offset} away, or the last token when that's past either end. */
    protected Token peek(int offset) {
        int idx = pos + offset;
        if (idx < 0 || idx >= tokens.size()) return tokens.get(tokens.size() - 1);
        return tokens.get(idx);
    }

    protected boolean check(TokenType type) {
        return pos < tokens.size() && tokens.get(pos).type() == type;
    }

    protected Token advance() {
        return tokens.get(pos++);
    }

    protected Token expect(TokenType type) {
        if (!check(type)) {
            Token actual = pos < tokens.size() ? tokens.get(pos) : null;
            throw error("Expected " + type + " but got " + (actual != null ? actual : "EOF") + " at position " + pos);
        }
        return advance();
    }
}
