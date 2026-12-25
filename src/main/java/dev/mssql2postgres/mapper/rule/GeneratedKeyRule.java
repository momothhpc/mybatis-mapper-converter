package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.xml.XmlAttribute;
import dev.mssql2postgres.mapper.xml.XmlElement;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * useGeneratedKeys without keyColumn. The PostgreSQL driver then returns every column of the row and MyBatis takes the
 * first one as the key, which is only right when the key is the first column.
 */
public final class GeneratedKeyRule implements SqlRule {

    private static final String RULE = "Khóa tự tăng";
    private static final Pattern UPPER_CASE = Pattern.compile("([A-Z])");

    @Override
    public void apply(SqlContext sql) {
        XmlElement statement = sql.element();
        XmlAttribute keyProperty = statement.attribute("keyProperty");
        boolean generated = "true".equals(statement.value("useGeneratedKeys"));
        if (!generated || keyProperty == null || statement.attribute("keyColumn") != null) {
            return;
        }
        String property = keyProperty.value().substring(keyProperty.value().lastIndexOf('.') + 1);
        String column = UPPER_CASE.matcher(property).replaceAll("_$1").toLowerCase(Locale.ROOT);
        sql.edits().insert(keyProperty.end(), " keyColumn=\"" + column + "\"");
        boolean guessed = !column.equals(property);
        sql.changedText(
                guessed ? Level.CHECK : Level.AUTO,
                RULE,
                statement.start(),
                statement.contentStart(),
                guessed ? "Tên cột suy ra từ keyProperty, kiểm lại có đúng tên cột khóa không." : null);
    }
}
