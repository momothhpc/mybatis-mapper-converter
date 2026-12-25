package dev.mssql2postgres.mapper.check;

/**
 * @param message what PostgreSQL answered; null when the statement passed
 * @param sql the rejected SQL near the error
 * @param unused true when no Java code seems to call a rejected statement
 */
public record CheckResult(
        String file, int line, String statement, Status status, String message, String sql, boolean unused) {

    public CheckResult asUnused() {
        return new CheckResult(file, line, statement, status, message, sql, true);
    }

    public enum Status {
        PASSED,
        /** PostgreSQL cannot parse it. */
        SYNTAX_ERROR,
        /** It parses, but does not fit the tables of the given schema. */
        SCHEMA_ERROR,
        /** Uses tables that the given schema does not have, such as per-warehouse tables; only the syntax was checked. */
        SYNTAX_ONLY
    }
}
