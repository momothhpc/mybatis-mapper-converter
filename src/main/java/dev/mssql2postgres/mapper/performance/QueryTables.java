package dev.mssql2postgres.mapper.performance;

import dev.mssql2postgres.mapper.convert.SqlContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Finds the tables of one query scope, without looking into its subqueries. */
final class QueryTables {

    /**
     * @param table table name in lower case; empty for a subquery in FROM
     * @param alias the name that columns are qualified with, in lower case
     * @param reference the same name as written in the statement, which may hold a ${...}
     * @param token index of the first token of the table
     */
    record Table(String table, String alias, String reference, int token) {
        boolean isSubquery() {
            return table.isEmpty();
        }
    }

    private static final Set<String> NOT_ALIASES = Set.of(
            "on",
            "where",
            "join",
            "left",
            "right",
            "inner",
            "full",
            "cross",
            "outer",
            "order",
            "group",
            "having",
            "limit",
            "offset",
            "union",
            "except",
            "intersect",
            "set",
            "using",
            "natural",
            "for",
            "fetch",
            "select");

    private QueryTables() {}

    /**
     * @param opening the parenthesis around the scope, or -1 at the top level
     * @param end index after the last token of the scope
     */
    static List<Table> of(SqlContext sql, int opening, int end) {
        List<Table> result = new ArrayList<>();
        for (int i = opening + 1; i < end; i++) {
            if (sql.enclosing(i) != opening || !startsTable(sql, i)) {
                continue;
            }
            boolean subquery = sql.isSymbol(i, "(") && sql.closing(i) >= 0;
            if (!subquery && !sql.token(i).isName()) {
                continue;
            }
            int next = subquery ? sql.closing(i) + 1 : i + 1;
            int alias = sql.isWord(next, "AS") ? next + 1 : next;
            // The first word inside <where> or <if> is never an alias; the tag itself stands for WHERE or AND.
            boolean named = alias < end
                    && sql.token(alias).element() == sql.token(i).element()
                    && sql.token(alias).isName()
                    && !NOT_ALIASES.contains(lower(sql, alias));
            String table = subquery ? "" : lower(sql, i);
            int name = named ? alias : i;
            result.add(new Table(
                    table, named ? lower(sql, alias) : table, sql.token(name).text(), i));
        }
        return result;
    }

    /** True right after FROM or JOIN, and after a comma of the FROM list. */
    private static boolean startsTable(SqlContext sql, int index) {
        if (sql.isWord(index, "LATERAL")) {
            return false;
        }
        if (sql.isWord(index - 1, "FROM", "JOIN", "UPDATE", "INTO", "LATERAL")) {
            return true;
        }
        if (!sql.isSymbol(index - 1, ",")) {
            return false;
        }
        for (int i = index - 2; i >= sql.scopeStart(index); i--) {
            if (sql.enclosing(i) == sql.enclosing(index)) {
                if (sql.isWord(i, "FROM")) {
                    return true;
                }
                if (sql.isWord(i, "SELECT", "WHERE", "BY", "SET", "ON", "VALUES", "WITH")) {
                    return false;
                }
            }
        }
        return false;
    }

    static String lower(SqlContext sql, int index) {
        return sql.token(index).text().replace("\"", "").toLowerCase(Locale.ROOT);
    }
}
