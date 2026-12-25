package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;

/** CROSS APPLY and OUTER APPLY as LATERAL joins. */
public final class ApplyRule implements SqlRule {

    private static final String RULE = "APPLY";

    @Override
    public void apply(SqlContext sql) {
        for (int i = 0; i < sql.size(); i++) {
            if (!sql.isWord(i + 1, "APPLY")) {
                continue;
            }
            if (sql.isWord(i, "CROSS")) {
                sql.edits().replace(sql.token(i).start(), sql.token(i + 1).end(), "CROSS JOIN LATERAL");
                sql.changed(Level.AUTO, RULE, i, i + 1, null);
            } else if (sql.isWord(i, "OUTER")) {
                outer(sql, i);
            }
        }
    }

    private static void outer(SqlContext sql, int index) {
        int source = sql.isSymbol(index + 2, "(") ? index + 2 : index + 3;
        int closing = sql.isSymbol(source, "(") ? sql.closing(source) : -1;
        int alias = closing < 0 ? -1 : sql.isWord(closing + 1, "AS") ? closing + 2 : closing + 1;
        if (alias < 0 || alias >= sql.size() || !sql.token(alias).isName() || !sql.inOneElement(index, alias)) {
            sql.unchanged(Level.MANUAL, RULE, index, index + 1, "Đổi thành LEFT JOIN LATERAL (...) bí_danh ON true.");
            return;
        }
        sql.edits().replace(sql.token(index).start(), sql.token(index + 1).end(), "LEFT JOIN LATERAL");
        sql.edits().insert(sql.token(alias).end(), " ON true");
        sql.changed(Level.AUTO, RULE, index, index + 1, "Thêm ON true sau bí danh.");
    }
}
