package dev.mssql2postgres.mapper.run;

import java.nio.file.Path;

/**
 * @param written true when the mappers were rewritten
 * @param reportPage the HTML report
 */
public record RunResult(boolean written, Path reportPage) {}
