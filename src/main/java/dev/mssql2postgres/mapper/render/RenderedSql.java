package dev.mssql2postgres.mapper.render;

import dev.mssql2postgres.mapper.xml.XmlElement;
import java.util.List;
import java.util.Set;

/**
 * A statement as MyBatis would send it for one combination of conditions.
 *
 * @param parameterTypes the jdbcType of $1, $2, ...; null where the mapper gives none
 * @param included the conditional elements that are part of this combination
 */
public record RenderedSql(String sql, List<String> parameterTypes, Set<XmlElement> included) {}
