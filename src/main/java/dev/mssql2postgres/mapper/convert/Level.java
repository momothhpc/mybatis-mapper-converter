package dev.mssql2postgres.mapper.convert;

public enum Level {
    /** Rewritten; same meaning. */
    AUTO,
    /** Rewritten or left as is; runs, but someone must confirm the result is the same. */
    CHECK,
    /** Not rewritten; must be done by hand. */
    MANUAL,
    /** Runs with the same result, but gets slow on PostgreSQL when the tables are large. */
    SLOW
}
