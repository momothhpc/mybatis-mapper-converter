package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.sql.SqlToken;
import dev.mssql2postgres.mapper.sql.TokenKind;
import dev.mssql2postgres.mapper.xml.XmlAttribute;
import dev.mssql2postgres.mapper.xml.XmlElement;
import dev.mssql2postgres.mapper.xml.XmlNode;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** JDBC types that the PostgreSQL driver does not support, in result maps and in #{...}. */
public final class JdbcTypeRule implements SqlRule {

    private static final String RULE = "jdbcType";
    private static final Pattern IN_PARAMETER = Pattern.compile("jdbcType\\s*=\\s*(\\w+)");

    @Override
    public void apply(SqlContext sql) {
        attributes(sql, sql.element());
        for (int i = 0; i < sql.size(); i++) {
            if (!sql.isKind(i, TokenKind.PARAMETER)) {
                continue;
            }
            SqlToken token = sql.token(i);
            Matcher matcher = IN_PARAMETER.matcher(token.text());
            if (matcher.find()) {
                String target = sql.config().jdbcTypes().get(matcher.group(1).toUpperCase(Locale.ROOT));
                if (target != null) {
                    sql.edits().replace(token.start() + matcher.start(1), token.start() + matcher.end(1), target);
                    sql.changed(Level.AUTO, RULE, i, i, null);
                }
            }
        }
    }

    private static void attributes(SqlContext sql, XmlElement element) {
        XmlAttribute attribute = element.attribute("jdbcType");
        if (attribute != null) {
            String target = sql.config().jdbcTypes().get(attribute.value().toUpperCase(Locale.ROOT));
            if (target != null) {
                sql.edits().replace(attribute.valueStart(), attribute.end() - 1, target);
                sql.changedText(Level.AUTO, RULE, element.start(), element.contentStart(), null);
            }
        }
        for (XmlNode child : element.children()) {
            if (child instanceof XmlElement nested) {
                attributes(sql, nested);
            }
        }
    }
}
