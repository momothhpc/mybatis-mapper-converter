package dev.mssql2postgres.mapper.convert;

import dev.mssql2postgres.mapper.config.ConversionConfig;
import dev.mssql2postgres.mapper.sql.SqlToken;
import dev.mssql2postgres.mapper.sql.SqlTokenizer;
import dev.mssql2postgres.mapper.sql.TokenKind;
import dev.mssql2postgres.mapper.xml.MapperDocument;
import dev.mssql2postgres.mapper.xml.XmlElement;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.function.IntUnaryOperator;

/** One statement or fragment as rules see it: tokens, matching parentheses, and where to record changes. */
public final class SqlContext {

    /** A range of tokens, end exclusive. */
    public record Range(int from, int to) {
        public boolean isEmpty() {
            return from >= to;
        }

        public int size() {
            return to - from;
        }
    }

    private record Pending(Level level, String rule, int start, int end, boolean changed, String advice) {}

    private static final int NONE = -1;

    private final MapperDocument document;
    private final XmlElement element;
    private final ConversionConfig config;
    private final TextEdits edits;
    private final List<SqlToken> tokens;
    private final int[] partner;
    private final int[] enclosing;
    private final List<Pending> pending = new ArrayList<>();

    public SqlContext(MapperDocument document, XmlElement element, ConversionConfig config, TextEdits edits) {
        this.document = document;
        this.element = element;
        this.config = config;
        this.edits = edits;
        this.tokens = SqlTokenizer.tokenize(document.text(), element);
        this.partner = new int[tokens.size()];
        this.enclosing = new int[tokens.size()];
        matchParentheses();
    }

    private void matchParentheses() {
        Arrays.fill(partner, NONE);
        Deque<Integer> open = new ArrayDeque<>();
        for (int i = 0; i < tokens.size(); i++) {
            if (tokens.get(i).isSymbol(")") && !open.isEmpty()) {
                int opening = open.pop();
                partner[opening] = i;
                partner[i] = opening;
            }
            enclosing[i] = open.isEmpty() ? NONE : open.peek();
            if (tokens.get(i).isSymbol("(")) {
                open.push(i);
            }
        }
    }

    public MapperDocument document() {
        return document;
    }

    public XmlElement element() {
        return element;
    }

    public ConversionConfig config() {
        return config;
    }

    public TextEdits edits() {
        return edits;
    }

    public String text() {
        return document.text();
    }

    public int size() {
        return tokens.size();
    }

    public SqlToken token(int index) {
        return tokens.get(index);
    }

    public boolean isWord(int index, String... words) {
        if (index < 0 || index >= tokens.size()) {
            return false;
        }
        return Arrays.stream(words).anyMatch(tokens.get(index)::isWord);
    }

    public boolean isSymbol(int index, String symbol) {
        return index >= 0 && index < tokens.size() && tokens.get(index).isSymbol(symbol);
    }

    public boolean isKind(int index, TokenKind kind) {
        return index >= 0 && index < tokens.size() && tokens.get(index).kind() == kind;
    }

    /** True for {@code word (} with a closing parenthesis, and not {@code alias.word (}. */
    public boolean isCall(int index, String... words) {
        return isWord(index, words)
                && isSymbol(index + 1, "(")
                && closing(index + 1) != NONE
                && !isSymbol(index - 1, ".");
    }

    /** Index of the matching parenthesis, or -1. */
    public int closing(int opening) {
        return partner[opening];
    }

    /** Index of the "(" around a token, or -1 at the top level. */
    public int enclosing(int index) {
        return enclosing[index];
    }

    /** Index after the last token of the query scope that a token belongs to. */
    public int scopeEnd(int index) {
        int opening = enclosing[index];
        return opening == NONE || partner[opening] == NONE ? tokens.size() : partner[opening];
    }

    public int scopeStart(int index) {
        return enclosing[index] + 1;
    }

    /** Arguments of the call whose "(" is given. */
    public List<Range> arguments(int opening) {
        return split(new Range(opening + 1, partner[opening]));
    }

    /** Splits a range at the commas that are not inside deeper parentheses. */
    public List<Range> split(Range range) {
        List<Range> parts = new ArrayList<>();
        if (range.isEmpty()) {
            return parts;
        }
        int from = range.from();
        for (int i = range.from(); i < range.to(); i++) {
            if (isSymbol(i, ",") && enclosing[i] == enclosing[range.from()]) {
                parts.add(new Range(from, i));
                from = i + 1;
            }
        }
        parts.add(new Range(from, range.to()));
        return parts;
    }

    public String source(Range range) {
        return document.text()
                .substring(
                        tokens.get(range.from()).start(),
                        tokens.get(range.to() - 1).end());
    }

    /** True when all tokens of the range sit in the same XML element, so they always appear together. */
    public boolean inOneElement(int from, int toInclusive) {
        XmlElement container = tokens.get(from).element();
        for (int i = from; i <= toInclusive; i++) {
            if (!container.isSelfOrAncestorOf(tokens.get(i).element())) {
                return false;
            }
        }
        return container == tokens.get(toInclusive).element();
    }

    public void changed(Level level, String rule, int fromToken, int toTokenInclusive, String advice) {
        report(level, rule, fromToken, toTokenInclusive, true, advice);
    }

    public void unchanged(Level level, String rule, int fromToken, int toTokenInclusive, String advice) {
        report(level, rule, fromToken, toTokenInclusive, false, advice);
    }

    private void report(Level level, String rule, int from, int to, boolean changed, String advice) {
        pending.add(new Pending(
                level, rule, tokens.get(from).start(), tokens.get(to).end(), changed, advice));
    }

    public void changedText(Level level, String rule, int start, int end, String advice) {
        pending.add(new Pending(level, rule, start, end, true, advice));
    }

    /** Findings with the final text; call after every rule has run. */
    public List<Finding> findings() {
        return findings(document::lineOf);
    }

    /**  lineOf gives the line to report for an offset in the text of this context */
    public List<Finding> findings(IntUnaryOperator lineOf) {
        String id = element.value("id");
        return pending.stream()
                .map(p -> new Finding(
                        p.level,
                        p.rule,
                        document.name(),
                        lineOf.applyAsInt(p.start),
                        id,
                        oneLine(document.text().substring(p.start, p.end)),
                        p.changed ? oneLine(edits.apply(document.text(), p.start, p.end)) : null,
                        p.advice))
                .toList();
    }

    private static String oneLine(String value) {
        return value.replaceAll("\\s+", " ").strip();
    }
}
