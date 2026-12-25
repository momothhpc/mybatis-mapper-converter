package dev.mssql2postgres.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import dev.mssql2postgres.mapper.config.ConversionConfigLoader;
import dev.mssql2postgres.mapper.convert.ConvertedMapper;
import dev.mssql2postgres.mapper.convert.Finding;
import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.MapperConverter;
import dev.mssql2postgres.mapper.xml.MapperXmlParser;
import java.io.IOException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MapperConverterTest {

    private MapperConverter converter;

    @BeforeEach
    void loadBundledRules() throws IOException {
        converter = new MapperConverter(ConversionConfigLoader.load(null));
    }

    private ConvertedMapper convert(String content) {
        return converter.convert(MapperXmlParser.parse("test.xml", "<mapper namespace=\"T\">" + content + "</mapper>"));
    }

    private String statement(String sql) {
        String open = "<mapper namespace=\"T\"><select id=\"q\">";
        String text = convert("<select id=\"q\">" + sql + "</select>").convertedText();
        return text.substring(open.length(), text.length() - "</select></mapper>".length());
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '~',
            value = {
                "select ISNULL(a, 0) from t | select COALESCE(a, 0) from t",
                "select getdate() | select LOCALTIMESTAMP(3)",
                "select convert(varchar(20), id) as id | select CAST(id AS varchar(20)) as id",
                "select CONVERT(VARCHAR, id) | select CAST(id AS varchar(30))",
                "select convert(decimal(18,4), ISNULL(a, 0) + 1) | select CAST(COALESCE(a, 0) + 1 AS decimal(18,4))",
                "select cast(a as float) | select cast(a as double precision)",
                "select [desc], [code] from t | select \"desc\", code from t",
                "select a as [city code] from t | select a as \"city code\" from t",
                "select a from t where b = N'x' | select a from t where b = 'x'",
                "select a from t with (nolock) where b = 1 | select a from t where b = 1",
                "select * from t cross apply f(t.a) x | select * from t CROSS JOIN LATERAL f(t.a) x",
                "delete t where id = 1 | delete from t where id = 1",
                "insert t (a) values (1) | insert INTO t (a) values (1)",
                "update t set t.a = 1, t.b = t.c where t.id = 1 | update t set a = 1, b = t.c where t.id = 1",
                "update t set a += #{n}, b = 2 | update t set a = a + #{n}, b = 2",
                "select ISJSON(t.j) = 1 | select t.j IS JSON",
                "select TRY_CAST(JSON_VALUE(t.j, '$.n') AS INT) | select JSON_VALUE(t.j::jsonb, '$.n' RETURNING integer)",
                "select a from t where b = #{b,jdbcType=NVARCHAR} | select a from t where b = #{b,jdbcType=VARCHAR}",
            })
    void rewritesExpressions(String before, String after) {
        assertThat(statement(before)).isEqualTo(after);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '~',
            value = {
                "select top 1 a from t order by a | select a from t order by a@LIMIT 1",
                "select TOP(#{n}) a from t; | select a from t LIMIT #{n};",
                "select top (#{p} * #{n}) a from t | select a from t@LIMIT (#{p} * #{n})",
                "select x.a from (select top 5 a from t) x | select x.a from (select a from t LIMIT 5) x",
                "with q as (select top 100 percent a from t) select a from q | with q as (select a from t) select a from q",
            })
    void movesTopToLimit(String before, String after) {
        assertThat(statement(before)).isEqualTo(after.replace('@', '\n'));
    }

    @Test
    void placesLimitAfterTrailingDynamicElementAndKeepsLineBreaks() {
        String where = " a from t\r\n\t\t<where>\r\n\t\t\ta = 1 -- last\r\n\t\t</where>\r\n\t";
        String before = "\r\n\t\tselect top 1" + where;
        String after = "\r\n\t\tselect" + where.stripTrailing() + "\r\n\t\tLIMIT 1\r\n\t";
        assertThat(statement(before)).isEqualTo(after);
    }

    @Test
    void leavesConditionalTopAndUnionToAPerson() {
        String conditional = "select <if test=\"n != null\">top(#{n})</if> a from t";
        String union = "select top 1 a from t union select a from u";
        assertThat(statement(conditional)).isEqualTo(conditional);
        assertThat(statement(union)).isEqualTo(union);
        assertThat(convert("<select id=\"q\">" + union + "</select>").findings())
                .extracting(Finding::level)
                .containsExactly(Level.MANUAL);
    }

    @Test
    void ignoresCommentsAndTestExpressions() {
        String sql = "<!-- select top 1 isnull(a, b) --> select a from t <if test=\"list[0] != null\">where a = 1</if>"
                + " -- isnull(a, b)\n";
        assertThat(statement(sql)).isEqualTo(sql);
    }

    @Test
    void reportsUpdateThatRepeatsItsTargetInFrom() {
        String risky = "<update id=\"u\">update a set x = b.x from t a join b on a.id = b.id</update>";
        String safe = "<update id=\"u\">update t set x = b.x from b where t.id = b.id</update>";
        assertThat(convert(risky).findings()).extracting(Finding::level).containsExactly(Level.MANUAL);
        assertThat(convert(safe).findings()).isEmpty();
    }

    @Test
    void keepsTheCaseOfMapKeys() {
        String mapper =
                "<select id=\"q\" resultType=\"java.util.HashMap\">select id, parent_id as parentId from t</select>";
        assertThat(convert(mapper).convertedText()).contains("parent_id as \"parentId\" from t");
    }

    @Test
    void namesTheGeneratedKeyColumn() {
        String mapper =
                "<insert id=\"i\" useGeneratedKeys=\"true\" keyProperty=\"id\">insert into t (a) values (1)</insert>";
        assertThat(convert(mapper).convertedText()).contains("keyProperty=\"id\" keyColumn=\"id\"");
    }

    @Test
    void replacesUnsupportedJdbcTypesInResultMaps() {
        String mapper =
                "<resultMap id=\"m\" type=\"X\"><result column=\"a\" property=\"a\" jdbcType=\"NVARCHAR\"/></resultMap>";
        assertThat(convert(mapper).convertedText()).contains("jdbcType=\"VARCHAR\"");
    }

    @Test
    void convertingTwiceChangesNothingMore() {
        String mapper =
                "<update id=\"c\">CREATE TABLE [t_${code}] ([id] bigint NOT NULL IDENTITY(1,1), a datetime, b tinyint)"
                        + "</update><select id=\"q\">select top 1 cast(a as datetime), convert(float, b), TRY_CAST(JSON_VALUE(j, '$.n') AS INT) from t"
                        + " outer apply (select top 1 c from u) x</select>";
        String once = convert(mapper).convertedText();
        ConvertedMapper twice = converter.convert(MapperXmlParser.parse("test.xml", once));
        assertThat(twice.convertedText()).isEqualTo(once);
        assertThat(twice.findings()).isEmpty();
        assertThat(once)
                .contains("CREATE TABLE t_${code} (id bigint NOT NULL GENERATED BY DEFAULT AS IDENTITY, a timestamp(3)")
                .contains("LEFT JOIN LATERAL (select c from u LIMIT 1) x ON true");
    }
}
