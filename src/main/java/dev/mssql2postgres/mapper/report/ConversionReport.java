package dev.mssql2postgres.mapper.report;

import dev.mssql2postgres.mapper.check.CheckResult;
import dev.mssql2postgres.mapper.convert.Finding;
import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.performance.SearchedColumn;
import dev.mssql2postgres.mapper.project.ProjectLineFinding;
import java.util.List;

/** @param serverVersion PostgreSQL that checked the statements; null when the check was skipped */
public record ConversionReport(
        List<String> sources,
        boolean written,
        int mapperCount,
        int changedMapperCount,
        List<Finding> findings,
        List<SearchedColumn> searchedColumns,
        List<CheckResult> checks,
        String serverVersion,
        List<ProjectLineFinding> projectLines) {

    public long count(Level level) {
        return findings.stream().filter(finding -> finding.level() == level).count();
    }

    public long count(CheckResult.Status status) {
        return checks.stream().filter(check -> check.status() == status).count();
    }
}
