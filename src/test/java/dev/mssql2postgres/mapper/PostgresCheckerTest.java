package dev.mssql2postgres.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import dev.mssql2postgres.mapper.check.CheckResult;
import dev.mssql2postgres.mapper.check.CheckResult.Status;
import dev.mssql2postgres.mapper.check.PostgresChecker;
import dev.mssql2postgres.mapper.config.ConversionConfigLoader;
import dev.mssql2postgres.mapper.convert.MapperConverter;
import dev.mssql2postgres.mapper.render.StatementRenderer;
import dev.mssql2postgres.mapper.xml.MapperDocument;
import dev.mssql2postgres.mapper.xml.MapperXmlParser;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class PostgresCheckerTest {

    private static PostgresChecker checker;

    @BeforeAll
    static void start() throws Exception {
        checker = new PostgresChecker(
                "CREATE TABLE stock (id bigint, code varchar(20) COLLATE ci, active boolean, qty integer);");
    }

    @AfterAll
    static void stop() throws Exception {
        checker.close();
    }

    private static CheckResult check(String sql) {
        MapperDocument document = MapperXmlParser.parse(
                "test.xml",
                "<mapper namespace=\"T\"><sql id=\"columns\">id, code</sql><select id=\"q\">" + sql
                        + "</select></mapper>");
        StatementRenderer renderer = new StatementRenderer(List.of(document), Map.of("order", "asc"));
        return checker.check(renderer, document, document.sqlElements().get(1));
    }

    @Test
    void acceptsDynamicSql() {
        CheckResult result =
                check("select <include refid=\"columns\"/> from stock <where><if test=\"a\">and id = #{id}</if>"
                        + "<if test=\"b\">and id in <foreach collection=\"ids\" item=\"i\" open=\"(\" close=\")\">#{i}</foreach></if>"
                        + "</where> order by ${page.sort} ${page.order}");
        assertThat(result.message()).isNull();
    }

    @Test
    void acceptsConditionsThatExcludeEachOther() {
        CheckResult result =
                check("select id from stock <if test=\"a\">order by id</if><if test=\"b\">order by code</if>");
        assertThat(result.status()).isEqualTo(Status.PASSED);
    }

    @Test
    void rejectsABrokenBranch() {
        CheckResult result = check(
                "select id from stock <choose><when test=\"a\">order by id</when><otherwise>order id</otherwise></choose>");
        assertThat(result.status()).isEqualTo(Status.SYNTAX_ERROR);
    }

    @Test
    void findsTypesThatDoNotFitTheSchema() {
        assertThat(check("select id from stock where active = 1").status()).isEqualTo(Status.SCHEMA_ERROR);
        assertThat(check("select coalesce(qty, '') from stock").status()).isEqualTo(Status.SCHEMA_ERROR);
        assertThat(check("select id from stock_${code}").status()).isEqualTo(Status.SYNTAX_ONLY);
        assertThat(check("select id from stock where code like concat('%', #{a}, #{b}, '%')")
                        .status())
                .isEqualTo(Status.PASSED);
    }

    @Test
    void convertedJsonReadsLikeSqlServer() throws Exception {
        String select = "<mapper namespace=\"T\"><select id=\"q\">select CASE WHEN ISJSON(j) = 1 THEN"
                + " TRY_CAST(JSON_VALUE(j, '$.bag') AS INT) END from t order by id</select></mapper>";
        MapperDocument original = MapperXmlParser.parse("test.xml", select);
        String text = new MapperConverter(ConversionConfigLoader.load(null))
                .convert(original)
                .convertedText();
        MapperDocument document = MapperXmlParser.parse("test.xml", text);
        String sql = new StatementRenderer(List.of(document), Map.of())
                .render(document, document.sqlElements().get(0), element -> true)
                .sql();
        try (EmbeddedPostgres server = EmbeddedPostgres.builder().start();
                Connection connection = server.getPostgresDatabase().getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute("create table t (id int, j text)");
            statement.execute(
                    "insert into t values (1, '{\"bag\":12}'), (2, '{\"bag\":\"7\"}'), (3, '{\"bag\":\"x\"}'),"
                            + " (4, 'broken'), (5, null), (6, '{}')");
            try (ResultSet rows = statement.executeQuery(sql)) {
                Integer[] expected = {12, 7, null, null, null, null};
                for (Integer value : expected) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getObject(1, Integer.class)).isEqualTo(value);
                }
            }
        }
    }
}
