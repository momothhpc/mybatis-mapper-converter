package dev.mssql2postgres.mapper.convert;

/**
 * One place in a mapper.
 *
 * @param statement id of the statement, fragment or result map
 * @param after the new text; null when nothing was changed
 */
public record Finding(
        Level level,
        String rule,
        String file,
        int line,
        String statement,
        String before,
        String after,
        String advice) {}
