package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.config.ConversionConfig.Construct;
import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.sql.TokenKind;

/** Reports the constructs listed in conversion.yml, and string concatenation with +. */
public final class ConstructRule implements SqlRule {

    @Override
    public void apply(SqlContext sql) {
        for (Construct construct : sql.config().constructs()) {
            String[] words = construct.match().split(" ");
            for (int i = 0; i < sql.size(); i++) {
                if (matches(sql, i, words) && !sql.isSymbol(i - 1, ".")) {
                    int last = i + words.length - 1;
                    boolean call = words[words.length - 1].equals("(") && sql.closing(last) >= 0;
                    String name = String.join(" ", words).replace(" (", "");
                    sql.unchanged(construct.level(), name, i, call ? sql.closing(last) : last, construct.advice());
                }
            }
        }
        concatenation(sql);
    }

    private static boolean matches(SqlContext sql, int index, String[] words) {
        for (int i = 0; i < words.length; i++) {
            boolean same = words[i].equals("(") ? sql.isSymbol(index + i, "(") : sql.isWord(index + i, words[i]);
            if (!same) {
                return false;
            }
        }
        return true;
    }

    private static void concatenation(SqlContext sql) {
        for (int i = 1; i < sql.size() - 1; i++) {
            if (sql.isSymbol(i, "+") && (isString(sql, i - 1) || isString(sql, i + 1))) {
                sql.unchanged(Level.MANUAL, "Nối chuỗi +", i - 1, i + 1, "Dùng || thay cho +.");
            }
        }
    }

    private static boolean isString(SqlContext sql, int index) {
        return sql.isKind(index, TokenKind.STRING) || sql.isKind(index, TokenKind.NATIONAL_STRING);
    }
}
