package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.sql.SqlToken;
import dev.mssql2postgres.mapper.sql.TokenKind;
import java.util.List;
import java.util.Locale;

/** ISNULL, LEN, GETDATE and other functions that only differ by name. */
public final class FunctionRule implements SqlRule {

    private static final String RULE = "Hàm";

    @Override
    public void apply(SqlContext sql) {
        for (int i = 0; i < sql.size(); i++) {
            if (!sql.isKind(i, TokenKind.WORD) || !sql.isCall(i, sql.token(i).text())) {
                continue;
            }
            SqlToken name = sql.token(i);
            String key = name.text().toUpperCase(Locale.ROOT);
            int closing = sql.closing(i + 1);
            String replacement = sql.config().callReplacements().get(key);
            String renamed = sql.config().functionRenames().get(key);
            if (replacement != null && closing == i + 2) {
                sql.edits().replace(name.start(), sql.token(closing).end(), replacement);
                sql.changed(Level.AUTO, RULE, i, closing, null);
            } else if (renamed != null) {
                sql.edits().replace(name.start(), name.end(), renamed);
                rename(sql, key, i, closing);
            }
        }
    }

    private static void rename(SqlContext sql, String key, int index, int closing) {
        List<SqlContext.Range> arguments = sql.arguments(index + 1);
        SqlContext.Range last = arguments.isEmpty() ? null : arguments.get(arguments.size() - 1);
        if (key.equals("ISNULL") && last.size() == 1 && sql.isKind(last.from(), TokenKind.STRING)) {
            sql.changed(
                    Level.CHECK,
                    RULE,
                    index,
                    closing,
                    "Giá trị thay thế là chuỗi: nếu cột là số hoặc ngày, PostgreSQL báo lỗi kiểu; SQL Server tự đổi.");
        } else if (key.equals("LEN")) {
            sql.changed(
                    Level.CHECK, RULE, index, closing, "LEN bỏ qua khoảng trắng cuối, length của varchar thì tính cả.");
        } else {
            sql.changed(Level.AUTO, RULE, index, closing, null);
        }
    }
}
