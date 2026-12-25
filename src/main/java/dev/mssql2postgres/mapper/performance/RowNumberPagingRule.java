package dev.mssql2postgres.mapper.performance;

import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.convert.SqlContext.Range;
import dev.mssql2postgres.mapper.performance.QueryTables.Table;
import dev.mssql2postgres.mapper.rule.SqlRule;
import dev.mssql2postgres.mapper.sql.SqlToken;
import dev.mssql2postgres.mapper.sql.SqlTokenizer;
import dev.mssql2postgres.mapper.sql.TokenKind;
import dev.mssql2postgres.mapper.xml.XmlElement;
import dev.mssql2postgres.mapper.xml.XmlNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * {@code WITH q AS (SELECT ROW_NUMBER() OVER (ORDER BY x) AS n, ... ) SELECT * FROM q WHERE n BETWEEN a AND b ORDER BY n}
 * becomes {@code SELECT ... ORDER BY x LIMIT ... OFFSET ...}. PostgreSQL numbers and sorts every row for the first form;
 * for the second it only keeps the rows of the page, or stops early on an index.
 */
public final class RowNumberPagingRule implements SqlRule {

    private static final String RULE = "Phân trang";
    private static final String REWRITTEN =
            "Đổi sang ORDER BY ... LIMIT ... OFFSET: PostgreSQL chỉ giữ các dòng của trang, không phải đánh số cả bảng. ctid là địa chỉ dòng, giữ thứ tự cố định để các trang không trùng hay mất dòng; thay bằng khóa chính cũng được.";
    private static final String NOT_REWRITTEN =
            "Phân trang bằng ROW_NUMBER phải đánh số mọi dòng. Đổi tay sang ORDER BY ... LIMIT ... OFFSET; tool không tự đổi vì ";

    /** Stands for the aliases of a fragment that is in another mapper. */
    private static final String UNKNOWN_ALIASES = "*";

    /**
     * @param select the SELECT inside the WITH query
     * @param order the expressions of the window's ORDER BY
     * @param comma the comma after the row number column
     * @param closing the parenthesis that ends the WITH query
     * @param first the parameter with the first row
     * @param last the parameter with the last row
     * @param end the last token of the statement
     */
    private record Paging(int with, int select, Range order, int comma, int closing, int first, int last, int end) {}

    @Override
    public void apply(SqlContext sql) {
        for (int i = 0; i < sql.size(); i++) {
            Paging paging = sql.isWord(i, "WITH") && sql.enclosing(i) < 0 ? match(sql, i) : null;
            if (paging == null) {
                continue;
            }
            String obstacle = obstacle(sql, paging);
            if (obstacle == null) {
                rewrite(sql, paging);
            } else {
                sql.unchanged(Level.SLOW, RULE, paging.with(), paging.comma() - 1, NOT_REWRITTEN + obstacle);
            }
        }
    }

    private static Paging match(SqlContext sql, int with) {
        int opening = with + 3;
        int select = with + 4;
        boolean opens = sql.isWord(with + 2, "AS")
                && sql.isSymbol(opening, "(")
                && sql.closing(opening) >= 0
                && sql.isWord(select, "SELECT")
                && sql.isCall(select + 1, "ROW_NUMBER")
                && sql.isWord(select + 4, "OVER")
                && sql.isSymbol(select + 5, "(")
                && sql.closing(select + 5) >= 0
                && sql.isWord(select + 6, "ORDER")
                && sql.isWord(select + 7, "BY");
        if (!opens) {
            return null;
        }
        int windowEnd = sql.closing(select + 5);
        int number = windowEnd + 2;
        int comma = windowEnd + 3;
        if (!sql.isWord(windowEnd + 1, "AS") || number >= sql.size() || !sql.isSymbol(comma, ",")) {
            return null;
        }
        int closing = sql.closing(opening);
        int first = matchTail(
                sql, closing + 1, sql.token(with + 1).text(), sql.token(number).text());
        if (first < 0) {
            return null;
        }
        return new Paging(with, select, new Range(select + 8, windowEnd), comma, closing, first, first + 2, first + 5);
    }

    /** Matches SELECT * FROM q WHERE n BETWEEN a AND b ORDER BY n; returns the index of a, or -1. */
    private static int matchTail(SqlContext sql, int from, String query, String number) {
        int first = from + 7;
        boolean matches = sql.isWord(from, "SELECT")
                && sql.isSymbol(from + 1, "*")
                && sql.isWord(from + 2, "FROM")
                && sql.isWord(from + 3, query)
                && sql.isWord(from + 4, "WHERE")
                && sql.isWord(from + 5, number)
                && sql.isWord(from + 6, "BETWEEN")
                && sql.isKind(first, TokenKind.PARAMETER)
                && sql.isWord(first + 1, "AND")
                && sql.isKind(first + 2, TokenKind.PARAMETER)
                && sql.isWord(first + 3, "ORDER")
                && sql.isWord(first + 4, "BY")
                && sql.isWord(first + 5, number);
        return matches ? first : -1;
    }

    /** Why the statement cannot be rewritten with the same result; null when it can. */
    private static String obstacle(SqlContext sql, Paging paging) {
        XmlElement container = sql.token(paging.with()).element();
        boolean split = !sql.inOneElement(paging.with(), paging.comma())
                || !sql.inOneElement(paging.closing(), paging.end())
                || sql.token(paging.closing()).element() != container;
        if (split) {
            return "câu nằm rải trong nhiều thẻ điều kiện.";
        }
        boolean continues = paging.end() + 1 < sql.size()
                && container.isSelfOrAncestorOf(sql.token(paging.end() + 1).element());
        if (continues) {
            return "sau câu phân trang còn SQL khác.";
        }
        for (int i = paging.select() + 1; i < paging.closing(); i++) {
            boolean ofQuery = sql.enclosing(i) == sql.enclosing(paging.select());
            if (ofQuery && sql.isWord(i, "UNION", "EXCEPT", "INTERSECT", "LIMIT", "OFFSET", "DISTINCT")) {
                return "bên trong có " + sql.token(i).text().toUpperCase(Locale.ROOT) + ".";
            }
        }
        String resultType = sql.element().value("resultType");
        if (resultType != null && resultType.toLowerCase(Locale.ROOT).contains("map")) {
            return "kết quả là Map nên code Java có thể đọc cột số dòng.";
        }
        String order = orderObstacle(sql, paging);
        if (order != null) {
            return order;
        }
        return tieBreakers(sql, paging) == null
                ? "không biết cột nào làm thứ tự duy nhất; thêm khóa chính vào cuối ORDER BY."
                : null;
    }

    /**
     * In a window, ORDER BY names a column of the tables. At the end of a query the same name means the output column
     * first, so a different expression with that alias would change the order.
     */
    private static String orderObstacle(SqlContext sql, Paging paging) {
        String order = sql.source(paging.order());
        if (order.contains("--") || order.contains("<") || order.contains("/*")) {
            return "ORDER BY có chú thích hoặc thẻ XML bên trong.";
        }
        Set<String> names = new HashSet<>();
        for (Range item : sql.split(paging.order())) {
            if (sql.isKind(item.from(), TokenKind.NUMBER) || sql.isKind(item.from(), TokenKind.STRING)) {
                return "ORDER BY theo hằng số.";
            }
            if (sql.token(item.from()).isName() && !sql.isSymbol(item.from() + 1, ".")) {
                names.add(sql.token(item.from()).text().toLowerCase(Locale.ROOT));
            }
        }
        Set<String> aliases = selectListAliases(sql, paging);
        if (!names.isEmpty() && aliases.contains(UNKNOWN_ALIASES)) {
            return "danh sách cột nằm ở mapper khác.";
        }
        return aliases.stream()
                .filter(names::contains)
                .findFirst()
                .map(name -> "\"" + name + "\" trong ORDER BY trùng với một bí danh cột.")
                .orElse(null);
    }

    /**
     * The row addresses of all tables, which make the order unique. Without them LIMIT may place rows with equal keys
     * differently on every page, so that some rows show twice and others never; ROW_NUMBER sorts all rows and does not.
     * Null when a row has no single address (GROUP BY, subquery) or a table may be missing from the statement.
     */
    private static List<String> tieBreakers(SqlContext sql, Paging paging) {
        int scope = sql.enclosing(paging.select());
        XmlElement container = sql.token(paging.with()).element();
        for (int i = paging.select(); i < paging.closing(); i++) {
            if (sql.enclosing(i) == scope && sql.isWord(i, "GROUP", "HAVING")) {
                return null;
            }
        }
        if (includesTables(sql, container)) {
            return null;
        }
        List<Table> tables = QueryTables.of(sql, scope, paging.closing());
        boolean plain = tables.stream()
                .allMatch(table -> !table.isSubquery()
                        && sql.token(table.token()).element() == container
                        && !sql.isSymbol(table.token() + 1, "("));
        if (tables.isEmpty() || !plain) {
            return null;
        }
        return tables.stream().map(table -> table.reference() + ".ctid").toList();
    }

    /** A JOIN hidden in a fragment would add a table that the token list does not show. */
    private static boolean includesTables(SqlContext sql, XmlElement parent) {
        for (XmlNode child : parent.children()) {
            if (!(child instanceof XmlElement element)) {
                continue;
            }
            if (element.name().equals("include")) {
                String wanted = element.value("refid");
                boolean safe = sql.document().sqlElements().stream()
                        .filter(fragment -> fragment.name().equals("sql") && wanted.equals(fragment.value("id")))
                        .findFirst()
                        .map(fragment -> SqlTokenizer.tokenize(sql.text(), fragment).stream()
                                .noneMatch(token -> token.isWord("JOIN") || token.isWord("GROUP")))
                        .orElse(false);
                if (!safe) {
                    return true;
                }
            }
            if (includesTables(sql, element)) {
                return true;
            }
        }
        return false;
    }

    /** Aliases of the select list, including the fragments it uses. */
    private static Set<String> selectListAliases(SqlContext sql, Paging paging) {
        Set<String> aliases = new HashSet<>();
        int from = paging.comma() + 1;
        while (from < paging.closing()
                && !(sql.isWord(from, "FROM") && sql.enclosing(from) == sql.enclosing(paging.select()))) {
            from++;
        }
        List<SqlToken> list = new ArrayList<>();
        for (int i = paging.comma() + 1; i < from; i++) {
            list.add(sql.token(i));
        }
        addAliases(list, aliases);
        int listStart = sql.token(paging.comma()).end();
        int listEnd = sql.token(from).start();
        addIncluded(sql, sql.element(), listStart, listEnd, aliases);
        return aliases;
    }

    private static void addIncluded(SqlContext sql, XmlElement parent, int start, int end, Set<String> aliases) {
        for (XmlNode child : parent.children()) {
            if (!(child instanceof XmlElement element)) {
                continue;
            }
            if (element.name().equals("include") && element.start() >= start && element.end() <= end) {
                String wanted = element.value("refid");
                sql.document().sqlElements().stream()
                        .filter(fragment -> fragment.name().equals("sql") && wanted.equals(fragment.value("id")))
                        .findFirst()
                        .ifPresentOrElse(
                                fragment -> addAliases(SqlTokenizer.tokenize(sql.text(), fragment), aliases),
                                () -> aliases.add(UNKNOWN_ALIASES));
            }
            addIncluded(sql, element, start, end, aliases);
        }
    }

    /** A name is an alias when it follows an expression, and not a comma or a dot; "x AS x" keeps its meaning. */
    private static void addAliases(List<SqlToken> tokens, Set<String> aliases) {
        for (int i = 1; i < tokens.size(); i++) {
            SqlToken token = tokens.get(i);
            SqlToken previous = tokens.get(i - 1);
            boolean alias = token.isName()
                    && !token.isWord("AS")
                    && !previous.isSymbol(",")
                    && !previous.isSymbol(".")
                    && !previous.isSymbol("(");
            boolean renamesItself =
                    previous.isWord("AS") && i > 1 && tokens.get(i - 2).text().equalsIgnoreCase(token.text());
            if (alias && !renamesItself) {
                aliases.add(token.text().toLowerCase(Locale.ROOT));
            }
        }
    }

    private static void rewrite(SqlContext sql, Paging paging) {
        String first = "GREATEST(CAST(" + sql.token(paging.first()).text() + " AS bigint), 1)";
        String last = "CAST(" + sql.token(paging.last()).text() + " AS bigint)";
        String order =
                sql.source(paging.order()).replaceAll("\\s+", " ") + ", " + String.join(", ", tieBreakers(sql, paging));
        SqlToken select = sql.token(paging.select());
        int listStart = sql.token(paging.comma()).end();
        while (Character.isWhitespace(sql.text().charAt(listStart))) {
            listStart++;
        }
        int closing = sql.token(paging.closing()).start();
        String separator = Character.isWhitespace(sql.text().charAt(closing - 1)) ? "" : " ";
        sql.edits().delete(sql.token(paging.with()).start(), select.start());
        sql.edits().delete(sql.token(paging.select() + 1).start(), listStart);
        sql.edits()
                .replace(
                        closing,
                        sql.token(paging.end()).end(),
                        separator + "ORDER BY " + order + " LIMIT GREATEST(" + last + " - " + first + " + 1, 0) OFFSET "
                                + first + " - 1");
        sql.changed(Level.AUTO, RULE, paging.closing(), paging.end(), REWRITTEN);
    }
}
