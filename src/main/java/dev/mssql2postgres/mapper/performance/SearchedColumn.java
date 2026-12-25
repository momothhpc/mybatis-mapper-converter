package dev.mssql2postgres.mapper.performance;

import java.util.List;

/**
 * A column that statements search with LIKE '%...%', which no ordinary index can serve.
 *
 * @param statements the statements that do it, as mapper.statement
 */
public record SearchedColumn(String table, String column, List<String> statements) {}
