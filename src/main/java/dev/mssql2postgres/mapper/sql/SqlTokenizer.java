package dev.mssql2postgres.mapper.sql;

import dev.mssql2postgres.mapper.xml.XmlElement;
import dev.mssql2postgres.mapper.xml.XmlNode;
import dev.mssql2postgres.mapper.xml.XmlText;
import java.util.ArrayList;
import java.util.List;

/** Splits the SQL of a mapper element into tokens in document order. XML and SQL comments are skipped. */
public final class SqlTokenizer {

    private static final List<String> LONG_SYMBOLS =
            List.of("&lt;=", "&lt;&gt;", "&gt;=", "&lt;", "&gt;", "&amp;", "<=", ">=", "<>", "!=", "||", "::");

    private final String text;
    private final List<SqlToken> tokens = new ArrayList<>();
    private int position;
    private int limit;
    private XmlElement element;

    private SqlTokenizer(String text) {
        this.text = text;
    }

    public static List<SqlToken> tokenize(String text, XmlElement root) {
        SqlTokenizer tokenizer = new SqlTokenizer(text);
        tokenizer.walk(root);
        return tokenizer.tokens;
    }

    private void walk(XmlElement parent) {
        for (XmlNode child : parent.children()) {
            if (child instanceof XmlElement nested) {
                walk(nested);
            } else if (child instanceof XmlText piece) {
                element = parent;
                position = piece.start();
                limit = piece.end();
                readPiece();
            }
        }
    }

    private void readPiece() {
        while (position < limit) {
            char c = text.charAt(position);
            if (Character.isWhitespace(c)) {
                position++;
            } else if (startsWith("--")) {
                position = endOf("\n", position, true);
            } else if (startsWith("/*")) {
                position = endOf("*/", position + 2, true);
            } else if (startsWith("#{")) {
                addDelimited(TokenKind.PARAMETER, "}", 2);
            } else if (c == '\'') {
                addString(TokenKind.STRING, position);
            } else if ((c == 'N' || c == 'n') && position + 1 < limit && text.charAt(position + 1) == '\'') {
                addString(TokenKind.NATIONAL_STRING, position + 1);
            } else if (c == '[') {
                addDelimited(TokenKind.BRACKETED, "]", 1);
            } else if (c == '"') {
                addDelimited(TokenKind.QUOTED, "\"", 1);
            } else if (Character.isDigit(c)) {
                addNumber();
            } else if (isNamePart(c) || startsWith("${")) {
                addName();
            } else {
                addSymbol();
            }
        }
    }

    private void addName() {
        int start = position;
        boolean onlySubstitution = startsWith("${");
        while (position < limit) {
            if (startsWith("${")) {
                onlySubstitution &= position == start;
                position = endOf("}", position, true);
            } else if (isNamePart(text.charAt(position)) && !startsWith("#{")) {
                onlySubstitution = false;
                position++;
            } else {
                break;
            }
        }
        add(onlySubstitution ? TokenKind.SUBSTITUTION : TokenKind.WORD, start);
    }

    private void addNumber() {
        int start = position;
        while (position < limit && (Character.isLetterOrDigit(text.charAt(position)) || text.charAt(position) == '.')) {
            position++;
        }
        add(TokenKind.NUMBER, start);
    }

    private void addString(TokenKind kind, int quote) {
        int start = position;
        int index = quote + 1;
        while (index < limit) {
            if (text.charAt(index) != '\'') {
                index++;
            } else if (index + 1 < limit && text.charAt(index + 1) == '\'') {
                index += 2;
            } else {
                position = index + 1;
                add(kind, start);
                return;
            }
        }
        position = limit;
        add(TokenKind.UNTERMINATED, start);
    }

    private void addDelimited(TokenKind kind, String closing, int openingLength) {
        int start = position;
        int end = endOf(closing, position + openingLength, false);
        position = end < 0 ? limit : end;
        add(end < 0 ? TokenKind.UNTERMINATED : kind, start);
    }

    private void addSymbol() {
        int start = position;
        String symbol = LONG_SYMBOLS.stream()
                .filter(this::startsWith)
                .findFirst()
                .orElse(text.substring(position, position + 1));
        position += symbol.length();
        add(TokenKind.SYMBOL, start);
    }

    private void add(TokenKind kind, int start) {
        tokens.add(new SqlToken(kind, text.substring(start, position), start, position, element));
    }

    private boolean startsWith(String prefix) {
        return position + prefix.length() <= limit && text.startsWith(prefix, position);
    }

    /** Offset after the marker; when it is missing, the end of the piece or -1. */
    private int endOf(String marker, int from, boolean orLimit) {
        int index = text.indexOf(marker, from);
        if (index < 0 || index + marker.length() > limit) {
            return orLimit ? limit : -1;
        }
        return index + marker.length();
    }

    private static boolean isNamePart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '@' || c == '#';
    }
}
