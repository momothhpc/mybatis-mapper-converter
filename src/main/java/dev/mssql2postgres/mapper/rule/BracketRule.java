package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.sql.SqlToken;
import dev.mssql2postgres.mapper.sql.TokenKind;
import java.util.Locale;
import java.util.regex.Pattern;

/** [name] becomes name, or "name" when PostgreSQL needs quotes. */
public final class BracketRule implements SqlRule {

    private static final String RULE = "Ngoặc vuông";
    private static final Pattern PLAIN = Pattern.compile("[A-Za-z_](\\w|\\$\\{[^}]*})*");
    private static final Pattern WITH_SPACES = Pattern.compile("\\w+( \\w+)+");

    @Override
    public void apply(SqlContext sql) {
        for (int i = 0; i < sql.size(); i++) {
            if (sql.isKind(i, TokenKind.UNTERMINATED)) {
                sql.unchanged(Level.MANUAL, RULE, i, i, "Chuỗi hoặc ngoặc vuông không đóng trong cùng một thẻ.");
            }
            if (!sql.isKind(i, TokenKind.BRACKETED)) {
                continue;
            }
            SqlToken token = sql.token(i);
            String name = token.text().substring(1, token.text().length() - 1).stripTrailing();
            String replacement;
            if (PLAIN.matcher(name).matches()) {
                boolean reserved = sql.config().reservedWords().contains(name.toLowerCase(Locale.ROOT));
                replacement = reserved ? '"' + name.toLowerCase(Locale.ROOT) + '"' : name;
            } else if (WITH_SPACES.matcher(name).matches()) {
                replacement = '"' + name + '"';
            } else {
                sql.unchanged(Level.MANUAL, RULE, i, i, "Tên trong ngoặc vuông có ký tự lạ.");
                continue;
            }
            sql.edits().replace(token.start(), token.end(), replacement);
            sql.changed(Level.AUTO, RULE, i, i, null);
        }
    }
}
