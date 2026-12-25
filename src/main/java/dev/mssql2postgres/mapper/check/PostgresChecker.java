package dev.mssql2postgres.mapper.check;

import dev.mssql2postgres.mapper.check.CheckResult.Status;
import dev.mssql2postgres.mapper.render.RenderedSql;
import dev.mssql2postgres.mapper.render.StatementRenderer;
import dev.mssql2postgres.mapper.xml.MapperDocument;
import dev.mssql2postgres.mapper.xml.XmlElement;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;

/**
 * Asks a real PostgreSQL, started by the tool on a random local port, whether it accepts the converted statements.
 * Statements are never executed: a plpgsql body is only parsed, and PREPARE only plans names and types.
 */
public final class PostgresChecker implements AutoCloseable {

    private static final String UNDEFINED_TABLE = "42P01";
    private static final String UNDEFINED_COLUMN = "42703";
    private static final String INDETERMINATE_TYPE = "42P18";
    private static final String UNKNOWN_TYPE = "unknown";
    private static final Pattern PARAMETER_NUMBER = Pattern.compile("parameter \\$(\\d+)");
    private static final int SNIPPET_BEFORE = 60;
    private static final int SNIPPET_LENGTH = 160;
    private static final Map<String, String> PARAMETER_TYPES = Map.of(
            "BIGINT", "bigint",
            "INTEGER", "integer",
            "SMALLINT", "smallint",
            "TINYINT", "smallint",
            "DECIMAL", "numeric",
            "NUMERIC", "numeric",
            "DOUBLE", "double precision",
            "VARCHAR", "varchar",
            "BIT", "boolean",
            "BOOLEAN", "boolean");

    private record Failure(Status status, String message, String snippet) {}

    private final EmbeddedPostgres server;
    private final Connection connection;
    private final boolean withSchema;

    /** @param schema DDL of the converted tables; null checks syntax only */
    public PostgresChecker(String schema) throws IOException, SQLException {
        server = EmbeddedPostgres.builder().start();
        connection = server.getPostgresDatabase().getConnection();
        withSchema = schema != null;
        if (withSchema) {
            execute(withoutCollation(schema));
        }
    }

    /** LIKE on a case-insensitive collation needs PostgreSQL 18, and the bundled server may be 17. */
    private static String withoutCollation(String schema) {
        return schema.replaceAll("(?i)\\s+COLLATE\\s+\"?ci\"?", "");
    }

    public String serverVersion() throws SQLException {
        return connection.getMetaData().getDatabaseProductVersion();
    }

    /**
     * A statement passes when every conditional piece of it is part of some accepted combination. Trying only "all
     * conditions hold" would reject mappers whose conditions exclude each other.
     */
    public CheckResult check(StatementRenderer renderer, MapperDocument document, XmlElement statement) {
        Set<XmlElement> conditions = renderer.conditions(document, statement);
        Set<XmlElement> uncovered = new HashSet<>(conditions);
        boolean anyPassed = false;
        boolean unknownTables = false;
        Failure firstFailure = null;
        for (Predicate<XmlElement> combination : combinations(conditions)) {
            if (anyPassed && uncovered.isEmpty()) {
                break;
            }
            RenderedSql rendered = renderer.render(document, statement, combination);
            if (rendered.sql().isEmpty()) {
                continue;
            }
            Failure failure = failureOf(rendered);
            unknownTables |= failure != null && failure.status() == Status.SYNTAX_ONLY;
            if (failure == null || failure.status() == Status.SYNTAX_ONLY) {
                anyPassed = true;
                uncovered.removeAll(rendered.included());
            } else if (firstFailure == null) {
                firstFailure = failure;
            }
        }
        boolean passed = anyPassed && uncovered.isEmpty();
        Failure failure = passed ? null : firstFailure;
        Status status = failure != null ? failure.status() : unknownTables ? Status.SYNTAX_ONLY : Status.PASSED;
        return new CheckResult(
                document.name(),
                document.lineOf(statement.start()),
                statement.value("id"),
                status,
                failure == null ? null : failure.message(),
                failure == null ? null : failure.snippet(),
                false);
    }

    private static List<Predicate<XmlElement>> combinations(Set<XmlElement> conditions) {
        List<Predicate<XmlElement>> result = new ArrayList<>();
        result.add(element -> true);
        for (XmlElement chosen : conditions) {
            if (!chosen.name().equals("if")) {
                result.add(element -> element.name().equals("if") || element == chosen);
            }
        }
        for (XmlElement chosen : conditions) {
            result.add(element ->
                    element.isSelfOrAncestorOf(chosen) || element.name().equals("otherwise"));
            result.add(element -> element != chosen);
        }
        result.add(element -> false);
        return result;
    }

    private Failure failureOf(RenderedSql rendered) {
        try {
            execute("CREATE OR REPLACE FUNCTION pg_temp.syntax_check() RETURNS void LANGUAGE plpgsql AS $check$ BEGIN\n"
                    + rendered.sql() + "\n; END $check$");
        } catch (SQLException e) {
            return failure(Status.SYNTAX_ERROR, e, rendered.sql());
        }
        boolean preparable = rendered.sql().matches("(?is)(select|insert|update|delete|merge|with)\\b.*")
                && !rendered.sql().replaceAll(";\\s*$", "").contains(";");
        if (!withSchema || !preparable) {
            return null;
        }
        List<String> types = new ArrayList<>(rendered.parameterTypes().stream()
                .map(type -> type == null ? UNKNOWN_TYPE : PARAMETER_TYPES.getOrDefault(type, UNKNOWN_TYPE))
                .toList());
        return schemaFailure(rendered.sql(), types);
    }

    /**
     * The mapper often gives no type for a parameter. Where PostgreSQL cannot infer one either, as in
     * concat('%', $1), the driver would send text, so text is tried.
     */
    private Failure schemaFailure(String sql, List<String> types) {
        String signature = types.isEmpty() ? "" : " (" + String.join(", ", types) + ")";
        try {
            execute("PREPARE schema_check" + signature + " AS " + sql);
            execute("DEALLOCATE schema_check");
            return null;
        } catch (SQLException e) {
            Matcher parameter = PARAMETER_NUMBER.matcher(e.getMessage());
            if (INDETERMINATE_TYPE.equals(e.getSQLState()) && parameter.find()) {
                int index = Integer.parseInt(parameter.group(1)) - 1;
                if (types.get(index).equals(UNKNOWN_TYPE)) {
                    types.set(index, "text");
                    return schemaFailure(sql, types);
                }
            }
            boolean unknownName = UNDEFINED_TABLE.equals(e.getSQLState()) || isSubstitutedColumn(e);
            return failure(unknownName ? Status.SYNTAX_ONLY : Status.SCHEMA_ERROR, e, sql);
        }
    }

    /** A ${...} column is rendered as "x", which no table has. */
    private static boolean isSubstitutedColumn(SQLException e) {
        return UNDEFINED_COLUMN.equals(e.getSQLState())
                && e.getMessage().matches("(?s).*column (\"x\"|\\w+\\.x) does not exist.*");
    }

    private void execute(String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.setEscapeProcessing(false);
            statement.execute(sql);
        }
    }

    private static Failure failure(Status status, SQLException e, String sql) {
        ServerErrorMessage server = e instanceof PSQLException pg ? pg.getServerErrorMessage() : null;
        String message = server == null ? e.getMessage() : server.getMessage();
        return new Failure(status, message, snippet(server == null ? 0 : position(server), sql));
    }

    /** Syntax errors inside the function body come as an internal position, PREPARE gives a normal one. */
    private static int position(ServerErrorMessage server) {
        return Math.max(server.getPosition(), server.getInternalPosition());
    }

    private static String snippet(int position, String sql) {
        int at = Math.min(position, sql.length());
        int from = Math.max(0, at - SNIPPET_BEFORE);
        int to = Math.min(sql.length(), from + SNIPPET_LENGTH);
        return sql.substring(from, to).replaceAll("\\s+", " ").strip();
    }

    @Override
    public void close() throws IOException, SQLException {
        connection.close();
        server.close();
    }
}
