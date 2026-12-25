package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.sql.SqlToken;
import dev.mssql2postgres.mapper.sql.TokenKind;

/** N'text' becomes 'text'. */
public final class NationalStringRule implements SqlRule {

    @Override
    public void apply(SqlContext sql) {
        for (int i = 0; i < sql.size(); i++) {
            boolean handledWithTableCheck = sql.isWord(i - 3, "OBJECTPROPERTY") || sql.isWord(i - 4, "OBJECTPROPERTY");
            if (sql.isKind(i, TokenKind.NATIONAL_STRING) && !handledWithTableCheck) {
                SqlToken token = sql.token(i);
                sql.edits().delete(token.start(), token.start() + 1);
                sql.changed(Level.AUTO, "Chuỗi N''", i, i, null);
            }
        }
    }
}
