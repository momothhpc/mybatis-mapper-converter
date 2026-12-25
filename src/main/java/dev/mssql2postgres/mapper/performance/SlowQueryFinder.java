package dev.mssql2postgres.mapper.performance;

import dev.mssql2postgres.mapper.config.ConversionConfig;
import dev.mssql2postgres.mapper.convert.Finding;
import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.SqlContext;
import dev.mssql2postgres.mapper.convert.SqlContext.Range;
import dev.mssql2postgres.mapper.convert.TextEdits;
import dev.mssql2postgres.mapper.performance.QueryTables.Table;
import dev.mssql2postgres.mapper.project.JavaCallers;
import dev.mssql2postgres.mapper.render.StatementRenderer;
import dev.mssql2postgres.mapper.sql.TokenKind;
import dev.mssql2postgres.mapper.xml.MapperDocument;
import dev.mssql2postgres.mapper.xml.MapperXmlParser;
import dev.mssql2postgres.mapper.xml.XmlElement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Looks in the converted statements, with their fragments filled in, for shapes that PostgreSQL runs much slower than
 * SQL Server on large tables. Statements that no Java code calls are left out.
 */
public final class SlowQueryFinder {

    private static final String RULE_NOT_IN = "NOT IN (SELECT)";
    private static final String RULE_PER_ROW = "Truy vấn con theo từng dòng";
    private static final String RULE_FUNCTION = "Hàm bọc cột lọc";
    private static final String RULE_UNORDERED_PAGE = "Phân trang không ORDER BY";

    private static final String ADVICE_NOT_IN =
            "PostgreSQL không đổi được NOT IN thành anti join; danh sách vượt work_mem thì dò lại cho từng dòng. Đổi sang NOT EXISTS (kết quả chỉ khác khi cột trong SELECT có NULL).";
    private static final String ADVICE_PER_ROW =
            "PostgreSQL chạy lại truy vấn con này cho từng dòng, kể cả các dòng bị OFFSET bỏ qua; SQL Server thường tự gộp thành JOIN. Cần index trên cột nối của bảng bên trong, hoặc đổi thành LEFT JOIN với GROUP BY.";
    private static final String ADVICE_FUNCTION =
            "Cột nằm trong hàm nên index thường không dùng được. Viết lại điều kiện trên cột trần, hoặc tạo index trên đúng biểu thức này.";
    private static final String ADVICE_UNORDERED_PAGE =
            "Tham số của câu này có trường phân trang, mà câu không có ORDER BY. Nếu màn hình có lật trang: SQL Server thường trả theo clustered index; PostgreSQL không có thứ tự cố định nên lật trang có thể trùng hoặc mất dòng. Thêm ORDER BY kết thúc bằng khóa chính.";

    private final ConversionConfig config;
    private final StatementRenderer renderer;
    private final JavaCallers callers;
    private final List<Finding> findings = new ArrayList<>();
    private final Map<String, Set<String>> searches = new LinkedHashMap<>();

    public SlowQueryFinder(ConversionConfig config, StatementRenderer renderer, JavaCallers callers) {
        this.config = config;
        this.renderer = renderer;
        this.callers = callers;
    }

    public SlowQueries find(List<MapperDocument> converted) {
        for (MapperDocument document : converted) {
            for (XmlElement element : document.sqlElements()) {
                boolean statement = !element.name().equals("sql");
                if (statement && callers.mayBeUsed(document.namespace(), element.value("id"))) {
                    inspect(document, element);
                }
            }
        }
        List<SearchedColumn> columns = searches.entrySet().stream()
                .map(entry -> {
                    String[] name = entry.getKey().split("\\.");
                    return new SearchedColumn(name[0], name[1], List.copyOf(entry.getValue()));
                })
                .sorted(Comparator.comparing(
                                (SearchedColumn column) -> -column.statements().size())
                        .thenComparing(SearchedColumn::table)
                        .thenComparing(SearchedColumn::column))
                .toList();
        return new SlowQueries(List.copyOf(findings), columns);
    }

    /** The two renderings cover the first branch and the fallback branch of every choose. */
    private void inspect(MapperDocument document, XmlElement element) {
        List<Predicate<XmlElement>> combinations =
                List.of(condition -> true, condition -> !condition.name().equals("when"));
        Set<String> reported = new HashSet<>();
        for (Predicate<XmlElement> combination : combinations) {
            String rendered = renderer.render(document, element, combination).sql();
            SqlContext sql = contextOf(document, element, rendered);
            notInSubquery(sql);
            subqueryPerRow(sql);
            functionAroundColumn(sql);
            if (element.name().equals("select")) {
                unorderedPage(sql, document);
            }
            containsSearch(sql, document, element);
            int line = document.lineOf(element.start());
            sql.findings(offset -> line).stream()
                    .filter(finding -> reported.add(finding.rule() + finding.before()))
                    .forEach(findings::add);
        }
    }

    private SqlContext contextOf(MapperDocument document, XmlElement element, String rendered) {
        String mapper =
                "<mapper><select id=\"" + element.value("id") + "\"><![CDATA[" + rendered + "]]></select></mapper>";
        MapperDocument single = MapperXmlParser.parse(document.name(), mapper);
        return new SqlContext(single, single.sqlElements().get(0), config, new TextEdits());
    }

    private static void notInSubquery(SqlContext sql) {
        for (int i = 0; i < sql.size(); i++) {
            boolean found = sql.isWord(i, "NOT")
                    && sql.isWord(i + 1, "IN")
                    && sql.isSymbol(i + 2, "(")
                    && sql.isWord(i + 3, "SELECT")
                    && sql.closing(i + 2) >= 0;
            if (found) {
                sql.unchanged(Level.SLOW, RULE_NOT_IN, i, sql.closing(i + 2), ADVICE_NOT_IN);
            }
        }
    }

    /** A scalar subquery in a select list, or a LATERAL one, that uses a column of the query around it. */
    private static void subqueryPerRow(SqlContext sql) {
        for (int i = 1; i < sql.size(); i++) {
            boolean subquery = sql.isSymbol(i, "(") && sql.isWord(i + 1, "SELECT") && sql.closing(i) >= 0;
            if (subquery && (sql.isWord(i - 1, "LATERAL") || inSelectList(sql, i)) && usesOuterAlias(sql, i)) {
                sql.unchanged(Level.SLOW, RULE_PER_ROW, i, sql.closing(i), ADVICE_PER_ROW);
            }
        }
    }

    private static boolean inSelectList(SqlContext sql, int index) {
        for (int i = index - 1; i >= sql.scopeStart(index); i--) {
            if (sql.enclosing(i) == sql.enclosing(index)) {
                if (sql.isWord(i, "SELECT")) {
                    return true;
                }
                if (sql.isWord(i, "FROM", "WHERE", "ON", "HAVING", "SET", "VALUES", "BY", "USING")) {
                    return false;
                }
            }
        }
        return false;
    }

    private static boolean usesOuterAlias(SqlContext sql, int opening) {
        int closing = sql.closing(opening);
        Set<String> inside =
                QueryTables.of(sql, opening, closing).stream().map(Table::alias).collect(Collectors.toSet());
        for (int i = opening + 1; i < closing - 1; i++) {
            boolean qualifier = sql.token(i).isName() && sql.isSymbol(i + 1, ".") && !sql.isSymbol(i - 1, ".");
            if (qualifier && !inside.contains(QueryTables.lower(sql, i))) {
                return true;
            }
        }
        return false;
    }

    private void functionAroundColumn(SqlContext sql) {
        String[] functions = config.wrappingFunctions().toArray(String[]::new);
        for (int i = 1; i < sql.size(); i++) {
            boolean call = sql.isCall(i, functions);
            if (!call || !startsCondition(sql, i)) {
                continue;
            }
            Range argument = sql.arguments(i + 1).get(0);
            int closing = sql.closing(i + 1);
            boolean column = sql.token(argument.from()).isName() && !sql.isSymbol(argument.from() + 1, "(");
            boolean compared = sql.isWord(closing + 1, "BETWEEN", "IN") || sql.isSymbol(closing + 1, "=");
            if (column && compared) {
                sql.unchanged(Level.SLOW, RULE_FUNCTION, i, closing + 1, ADVICE_FUNCTION);
            }
        }
    }

    private static boolean startsCondition(SqlContext sql, int index) {
        int before = index - 1;
        while (sql.isSymbol(before, "(")) {
            before--;
        }
        return sql.isWord(before, "WHERE", "AND", "OR", "ON");
    }

    private void unorderedPage(SqlContext sql, MapperDocument document) {
        if (!callers.isPaged(document.namespace(), sql.element().value("id"))) {
            return;
        }
        boolean ordered = false;
        boolean oneRow = sql.isCall(1, "COUNT", "SUM", "MAX", "MIN", "AVG", "COALESCE");
        for (int i = 0; i < sql.size(); i++) {
            ordered |= sql.enclosing(i) < 0 && sql.isWord(i, "ORDER");
        }
        if (!ordered && !oneRow && sql.size() > 0) {
            sql.unchanged(Level.CHECK, RULE_UNORDERED_PAGE, 0, Math.min(sql.size() - 1, 3), ADVICE_UNORDERED_PAGE);
        }
    }

    private void containsSearch(SqlContext sql, MapperDocument document, XmlElement element) {
        for (int i = 1; i < sql.size(); i++) {
            if (!sql.isWord(i, "LIKE", "ILIKE") || !startsWithWildcard(sql, i + 1)) {
                continue;
            }
            int column = sql.isWord(i - 1, "NOT") ? i - 2 : i - 1;
            if (column < 0 || !sql.token(column).isName()) {
                continue;
            }
            String table = tableOf(sql, column);
            if (table != null) {
                String mapper = document.name().replaceAll("^.*/|\\.xml$", "");
                searches.computeIfAbsent(table + "." + QueryTables.lower(sql, column), key -> new TreeSet<>())
                        .add(mapper + "." + element.value("id"));
            }
        }
    }

    private static boolean startsWithWildcard(SqlContext sql, int index) {
        int pattern = index;
        while (sql.isSymbol(pattern, "(") || sql.isWord(pattern, "CONCAT")) {
            pattern++;
        }
        return sql.isKind(pattern, TokenKind.STRING)
                && sql.token(pattern).text().startsWith("'%");
    }

    /** The table of a column, or null when the statement does not tell. */
    private static String tableOf(SqlContext sql, int column) {
        String alias = sql.isSymbol(column - 1, ".") ? QueryTables.lower(sql, column - 2) : null;
        for (int inner = column; ; inner = sql.enclosing(inner)) {
            int opening = sql.enclosing(inner);
            int end = opening < 0 ? sql.size() : sql.scopeEnd(inner);
            List<Table> tables = QueryTables.of(sql, opening, end);
            for (Table table : tables) {
                if (table.alias().equals(alias)) {
                    return table.isSubquery() ? null : table.table();
                }
            }
            if (alias == null && !tables.isEmpty()) {
                Table only = tables.get(0);
                return tables.size() > 1 || only.isSubquery() ? null : only.table();
            }
            if (opening < 0) {
                return null;
            }
        }
    }
}
