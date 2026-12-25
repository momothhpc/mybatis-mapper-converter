package dev.mssql2postgres.mapper.performance;

import dev.mssql2postgres.mapper.convert.Finding;
import java.util.List;

/** What the search for slow statements found. */
public record SlowQueries(List<Finding> findings, List<SearchedColumn> searchedColumns) {}
