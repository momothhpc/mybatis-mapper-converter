package dev.mssql2postgres.mapper.run;

import dev.mssql2postgres.mapper.database.DatabaseType;
import java.nio.file.Path;
import java.util.List;

/**
 * What to convert and how, from the command line or the menu.
 *
 * @param from database the mappers are written for
 * @param to database they are rewritten for
 * @param sources module folders, rewritten in place
 * @param out folder for reports; each run gets its own subfolder
 * @param config rules file that replaces the bundled conversion.yml; null uses the bundled one
 * @param schemas V1__tables.sql files made by the data tool; empty checks syntax only
 * @param skipCheck do not start PostgreSQL
 */
public record RunOptions(
        DatabaseType from,
        DatabaseType to,
        List<Path> sources,
        Path out,
        Path config,
        List<Path> schemas,
        boolean skipCheck) {}
