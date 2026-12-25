package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.convert.SqlContext.Range;
import dev.mssql2postgres.mapper.sql.SqlToken;
import dev.mssql2postgres.mapper.sql.TokenKind;
import dev.mssql2postgres.mapper.xml.XmlElement;

/** SELECT TOP n ... becomes SELECT ... LIMIT n at the end of the same query. */
public final class TopRule implements SqlRule {

    private static final String RULE = "TOP";

    @Override
    public void apply(SqlContext sql) {
        for (int i = 0; i < sql.size(); i++) {
            if (!sql.isWord(i, "TOP") || i + 1 >= sql.size()) {
                continue;
            }
            Range count = countAfter(sql, i);
            if (count == null) {
                continue;
            }
            if (!sql.isWord(i - 1, "SELECT", "DISTINCT", "ALL")) {
                manual(sql, i, count, "TOP trong UPDATE/DELETE: lọc bằng WHERE id IN (SELECT id ... LIMIT n).");
            } else if (sql.isWord(count.to(), "PERCENT")) {
                percent(sql, i, count);
            } else if (sql.isWord(count.to(), "WITH") && sql.isWord(count.to() + 1, "TIES")) {
                manual(sql, i, count, "TOP n WITH TIES: dùng FETCH FIRST n ROWS WITH TIES.");
            } else {
                moveToLimit(sql, i, count);
            }
        }
    }

    private static Range countAfter(SqlContext sql, int top) {
        int next = top + 1;
        if (sql.isSymbol(next, "(")) {
            return sql.closing(next) < 0 ? null : new Range(next, sql.closing(next) + 1);
        }
        boolean isCount = sql.isKind(next, TokenKind.NUMBER)
                || sql.isKind(next, TokenKind.PARAMETER)
                || sql.isKind(next, TokenKind.SUBSTITUTION);
        return isCount ? new Range(next, next + 1) : null;
    }

    private static void percent(SqlContext sql, int top, Range count) {
        int percent = count.to();
        if (!sql.source(count).replaceAll("[()\\s]", "").equals("100") || percent + 1 >= sql.size()) {
            manual(sql, top, count, "TOP n PERCENT: PostgreSQL không có.");
            return;
        }
        remove(sql, top, percent);
        sql.changed(Level.AUTO, RULE, top - 1, percent, "TOP 100 PERCENT lấy hết nên bỏ được.");
    }

    private static void moveToLimit(SqlContext sql, int top, Range count) {
        int last = count.to() - 1;
        if (count.to() >= sql.size() || !sql.inOneElement(top, last)) {
            manual(sql, top, count, "Không xác định được phạm vi của TOP.");
            return;
        }
        int scopeEnd = sql.scopeEnd(top);
        for (int i = sql.scopeStart(top); i < scopeEnd; i++) {
            if (sql.isWord(i, "UNION", "EXCEPT", "INTERSECT") && sql.enclosing(i) == sql.enclosing(top)) {
                manual(sql, top, count, "TOP nằm trong UNION: đặt riêng câu SELECT này vào ngoặc rồi thêm LIMIT.");
                return;
            }
        }
        String limit = "LIMIT " + limitValue(sql, count);
        if (!insertAtEnd(sql, top, scopeEnd, limit)) {
            manual(
                    sql,
                    top,
                    count,
                    "TOP nằm trong thẻ điều kiện: bỏ TOP, đặt lại đúng thẻ điều kiện đó ở cuối câu với LIMIT bên trong. Trong mảnh <sql> thì thêm LIMIT ở câu dùng nó.");
            return;
        }
        remove(sql, top, last);
        sql.changed(Level.AUTO, RULE, top - 1, last, "Thêm \"" + limit + "\" ở cuối câu SELECT.");
    }

    private static String limitValue(SqlContext sql, Range count) {
        boolean wrappedSingle = count.size() == 3;
        return wrappedSingle ? sql.token(count.from() + 1).text() : sql.source(count);
    }

    /** Puts the clause at the end of the query, in an element that is rendered whenever TOP is. */
    private static boolean insertAtEnd(SqlContext sql, int top, int scopeEnd, String clause) {
        XmlElement container = sql.token(top).element();
        if (scopeEnd < sql.size()) {
            SqlToken closing = sql.token(scopeEnd);
            if (closing.element() != container) {
                return false;
            }
            sql.edits().insert(closing.start(), " " + clause);
            return true;
        }
        boolean fragment = sql.element().name().equals("sql");
        boolean continuesOutside =
                !container.isSelfOrAncestorOf(sql.token(sql.size() - 1).element());
        if (fragment || sql.enclosing(top) >= 0 || continuesOutside) {
            return false;
        }
        if (sql.isSymbol(sql.size() - 1, ";")) {
            sql.edits().insert(sql.token(sql.size() - 1).start(), " " + clause);
            return true;
        }
        int end = container.contentEnd();
        while (Character.isWhitespace(sql.text().charAt(end - 1))) {
            end--;
        }

        sql.edits()
                .insert(
                        end,
                        lineBreak(sql.text())
                                + indentation(sql.text(), sql.token(top - 1).start())
                                + clause);
        return true;
    }

    private static String lineBreak(String text) {
        return text.contains("\r\n") ? "\r\n" : "\n";
    }

    private static String indentation(String text, int offset) {
        int lineStart = text.lastIndexOf('\n', offset - 1) + 1;
        int index = lineStart;
        while (text.charAt(index) == ' ' || text.charAt(index) == '\t') {
            index++;
        }
        return text.substring(lineStart, index);
    }

    /** Deletes the tokens and the whitespace after them. */
    private static void remove(SqlContext sql, int from, int toInclusive) {
        int end = sql.token(toInclusive).end();
        while (Character.isWhitespace(sql.text().charAt(end))) {
            end++;
        }
        sql.edits().delete(sql.token(from).start(), end);
    }

    private static void manual(SqlContext sql, int top, Range count, String advice) {
        sql.unchanged(Level.MANUAL, RULE, top, count.to() - 1, advice);
    }
}
