package dev.mssql2postgres.mapper.rule;

import dev.mssql2postgres.mapper.convert.SqlContext;

/** Rewrites or reports one kind of T-SQL construct in a statement. */
public interface SqlRule {

    void apply(SqlContext sql);
}
