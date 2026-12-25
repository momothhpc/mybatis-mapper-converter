package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.convert.SqlContext.Range;
import dev.mssql2postgres.mapper.sql.SqlToken;
import dev.mssql2postgres.mapper.sql.TokenKind;
import java.util.Locale;
import java.util.Set;

/**
 * Statements that return a Map. The keys are the column labels, and PostgreSQL lower-cases unquoted labels, so
 * map.get("parentId") would silently return null. Aggregates also change their Java type.
 */
public final class MapResultRule implements SqlRule {

    private static final String RULE = "Kết quả Map";
    private static final Set<String> MAP_TYPES =
            Set.of("map", "hashmap", "java.util.map", "java.util.hashmap", "java.util.linkedhashmap");

    @Override
    public void apply(SqlContext sql) {
        String resultType = sql.element().value("resultType");
        if (resultType == null || !MAP_TYPES.contains(resultType.toLowerCase(Locale.ROOT))) {
            return;
        }
        for (int i = 0; i < sql.size(); i++) {
            if (sql.isWord(i, "SELECT") && sql.enclosing(i) < 0) {
                selectList(sql, i);
            }
        }
    }

    private static void selectList(SqlContext sql, int select) {
        int end = select + 1;
        while (end < sql.size() && !(sql.isWord(end, "FROM") && sql.enclosing(end) < 0)) {
            end++;
        }
        for (Range item : sql.split(new Range(select + 1, end))) {
            if (item.isEmpty()) {
                continue;
            }
            int last = item.to() - 1;
            if (sql.isKind(last, TokenKind.WORD) && !sql.isWord(last, "END")) {
                label(sql, item, last);
            }
            aggregate(sql, item);
        }
    }

    private static void label(SqlContext sql, Range item, int last) {
        SqlToken token = sql.token(last);
        if (token.text().equals(token.text().toLowerCase(Locale.ROOT))
                || token.text().contains("${")) {
            return;
        }
        boolean isColumn = last == item.from() || sql.isSymbol(last - 1, ".");
        String quoted = '"' + token.text() + '"';
        if (isColumn) {
            sql.edits().insert(token.end(), " AS " + quoted);
        } else {
            sql.edits().replace(token.start(), token.end(), quoted);
        }
        boolean usedElsewhere = false;
        for (int i = 0; i < sql.size(); i++) {
            boolean inItem = i >= item.from() && i < item.to();
            usedElsewhere |= !inItem && !isColumn && sql.isWord(i, token.text()) && !sql.isSymbol(i - 1, ".");
        }
        sql.changed(
                usedElsewhere ? Level.CHECK : Level.AUTO,
                RULE,
                item.from(),
                last,
                usedElsewhere
                        ? "Tên này còn dùng ở chỗ khác trong câu (ORDER BY...), chỗ đó cũng phải để trong nháy kép."
                        : "Giữ nguyên chữ hoa của khóa Map; không có nháy kép thì PostgreSQL đổi thành chữ thường.");
    }

    private static void aggregate(SqlContext sql, Range item) {
        for (int i = item.from(); i < item.to(); i++) {
            if (sql.isCall(i, "SUM", "COUNT")) {
                sql.unchanged(
                        Level.CHECK,
                        RULE,
                        i,
                        sql.closing(i + 1),
                        "Kiểu Java trong Map đổi: COUNT và SUM(int) ra Long thay vì Integer, SUM(bigint) ra BigDecimal"
                                + " thay vì Long. Code Java ép (Integer) hoặc (Long) sẽ lỗi.");
                return;
            }
        }
    }
}
