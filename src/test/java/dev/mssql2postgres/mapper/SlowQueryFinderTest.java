package dev.mssql2postgres.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import dev.mssql2postgres.mapper.config.ConversionConfig;
import dev.mssql2postgres.mapper.config.ConversionConfig.PagedParameter;
import dev.mssql2postgres.mapper.config.ConversionConfigLoader;
import dev.mssql2postgres.mapper.convert.Finding;
import dev.mssql2postgres.mapper.performance.SearchedColumn;
import dev.mssql2postgres.mapper.performance.SlowQueries;
import dev.mssql2postgres.mapper.performance.SlowQueryFinder;
import dev.mssql2postgres.mapper.project.JavaCallers;
import dev.mssql2postgres.mapper.render.StatementRenderer;
import dev.mssql2postgres.mapper.xml.MapperDocument;
import dev.mssql2postgres.mapper.xml.MapperXmlParser;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SlowQueryFinderTest {

    private static SlowQueries find(String content, String... javaSources) throws IOException {
        MapperDocument document = MapperXmlParser.parse(
                "app/OrderMapper.xml", "<mapper namespace=\"app.OrderDao\">" + content + "</mapper>");
        StatementRenderer renderer = new StatementRenderer(List.of(document), Map.of());
        ConversionConfig config = ConversionConfigLoader.load(null);
        JavaCallers callers = new JavaCallers(List.of(javaSources), new PagedParameter("Paging", "paging"));
        return new SlowQueryFinder(config, renderer, callers).find(List.of(document));
    }

    private static List<String> rules(String sql) throws IOException {
        return find("<select id=\"q\">" + sql + "</select>").findings().stream()
                .map(Finding::rule)
                .toList();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '~',
            value = {
                "select a from t where a not in (select a from u) | NOT IN (SELECT)",
                "select a, (select sum(x) from u where u.id = t.id) from t | Truy vấn con theo từng dòng",
                "select a from t join lateral (select x from u where u.id = t.id) y on true | Truy vấn con theo từng dòng",
                "select a from t where COALESCE(t.a, 0) = 1 | Hàm bọc cột lọc",
            })
    void findsSlowShapes(String sql, String rule) throws IOException {
        assertThat(rules(sql)).containsExactly(rule);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '~',
            value = {
                "select a from t where a not in (1, 2)",
                "select a, (select max(u.x) from u) from t",
                "select COALESCE(a, 0) from t where a = COALESCE(#{a}, 0)",
                "select a from t where exists (select 1 from u where u.id = t.id)",
            })
    void acceptsOrdinaryStatements(String sql) throws IOException {
        assertThat(rules(sql)).isEmpty();
    }

    @Test
    void collectsSearchedColumnsWithTheirTables() throws IOException {
        SlowQueries result = find("<sql id=\"filter\"><if test=\"n\">and o.name like CONCAT('%', #{n}, '%')</if></sql>"
                + "<select id=\"q\">select o.id from orders o join shop s on s.id = o.id"
                + " where s.code like '%' || #{c} and o.no like CONCAT(#{p}, '%') <include refid=\"filter\"/></select>"
                + "<select id=\"r\">select id from orders where name like '%${n}%'</select>");
        assertThat(result.searchedColumns())
                .containsExactly(
                        new SearchedColumn("orders", "name", List.of("OrderMapper.q", "OrderMapper.r")),
                        new SearchedColumn("shop", "code", List.of("OrderMapper.q")));
    }

    @Test
    void reportsPagedStatementsWithoutOrderAndSkipsUnusedOnes() throws IOException {
        String mapper = "<select id=\"page\">select id from t</select>"
                + "<select id=\"sorted\">select id from t order by id</select>"
                + "<select id=\"total\">select count(1) from t</select>"
                + "<select id=\"dead\">select id from t where id not in (select id from u)</select>";
        SlowQueries result = find(
                mapper,
                "class OrderQuery { private Paging<Object> paging; }",
                "interface OrderDao { List<X> page(OrderQuery query); List<X> sorted(OrderQuery query);"
                        + " int total(OrderQuery query); List<X> dead(); }",
                "class S { OrderDao dao; void f() { dao.page(q); dao.sorted(q); dao.total(q); } }");
        assertThat(result.findings()).extracting(Finding::statement).containsExactly("page");
    }
}
