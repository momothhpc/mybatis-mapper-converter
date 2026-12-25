package dev.mssql2postgres.mapper.sql;

import dev.mssql2postgres.mapper.xml.XmlElement;

/** A SQL token with its offsets in the mapper file and the element that directly contains it. */
public record SqlToken(TokenKind kind, String text, int start, int end, XmlElement element) {

    public boolean isWord(String word) {
        return kind == TokenKind.WORD && text.equalsIgnoreCase(word);
    }

    public boolean isSymbol(String symbol) {
        return kind == TokenKind.SYMBOL && text.equals(symbol);
    }

    public boolean isName() {
        return kind == TokenKind.WORD || kind == TokenKind.BRACKETED || kind == TokenKind.QUOTED;
    }
}
