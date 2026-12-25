package dev.mssql2postgres.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import dev.mssql2postgres.mapper.config.ConversionConfigLoader;
import dev.mssql2postgres.mapper.convert.ConvertedMapper;
import dev.mssql2postgres.mapper.convert.Finding;
import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.MapperConverter;
import dev.mssql2postgres.mapper.xml.MapperXmlParser;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RowNumberPagingRuleTest {

    private static final String PAGE =
            ") SELECT * FROM query WHERE __row_number__ BETWEEN #{startRow} AND #{endRow}" + " ORDER BY __row_number__";

    private static ConvertedMapper convert(String content) throws IOException {
        return new MapperConverter(ConversionConfigLoader.load(null))
                .convert(MapperXmlParser.parse("test.xml", "<mapper namespace=\"T\">" + content + "</mapper>"));
    }

    private static String paged(String order, String rest) {
        return "<select id=\"q\" resultMap=\"m\">WITH query AS (SELECT TOP 100 PERCENT ROW_NUMBER() OVER (order by "
                + order + ") as __row_number__ , " + rest + PAGE + "</select>";
    }

    @Test
    void sortsByTheWindowOrderAndTheRowAddresses() throws IOException {
        ConvertedMapper mapper =
                convert(paged("a.[no] desc", "a.no from t a left join u on u.id = a.id <where>a.x = 1</where>"));
        assertThat(mapper.convertedText())
                .contains("<select id=\"q\" resultMap=\"m\">SELECT a.no from t a left join u")
                .contains("</where> ORDER BY a.no desc, a.ctid, u.ctid LIMIT GREATEST(")
                .doesNotContain("ROW_NUMBER", "__row_number__");
        assertThat(mapper.findings())
                .filteredOn(finding -> finding.rule().equals("Phân trang"))
                .extracting(Finding::level)
                .containsExactly(Level.AUTO);
    }

    @Test
    void doesNotTakeTheFirstWordOfAWhereTagForAnAlias() throws IOException {
        String where = "<where>lc_code = 1</where>";
        assertThat(convert(paged("no", "no from stock " + where)).convertedText())
                .contains("ORDER BY no, stock.ctid LIMIT");
        assertThat(convert(paged("no", "no from stock_${lcCode} " + where)).convertedText())
                .contains("ORDER BY no, stock_${lcCode}.ctid LIMIT");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "x.no as code from t x",
                "code, count(1) from t group by code",
                "code from (select code from t) x",
                "code from t <if test=\"a\">join u on u.id = t.id</if>",
                "code from t union select code from u",
                "<include refid=\"other.columns\"/> from t",
            })
    void leavesStatementsWhoseOrderCouldChange(String rest) throws IOException {
        ConvertedMapper mapper = convert(paged("code", rest));
        assertThat(mapper.convertedText()).contains("ROW_NUMBER");
        assertThat(mapper.findings())
                .filteredOn(finding -> finding.rule().equals("Phân trang"))
                .extracting(Finding::level)
                .containsExactly(Level.SLOW);
    }

    @Test
    void reportsTheLineOfTheOriginalFile() throws IOException {
        String first = "<select id=\"p\">select top 1 a\nfrom t</select>\n";
        assertThat(convert(first + paged("t.a", "t.a from t")).findings())
                .filteredOn(finding -> finding.rule().equals("Phân trang"))
                .extracting(Finding::line)
                .containsExactly(3);
    }

    @Test
    void pagesHoldEveryRowOnceAndMatchTheOldBounds() throws Exception {
        String converted = convert(paged("t.a", "t.id from t")).convertedText();
        String sql = converted.substring(converted.indexOf("SELECT"), converted.indexOf("</select>"));
        try (EmbeddedPostgres server = EmbeddedPostgres.builder().start();
                Connection connection = server.getPostgresDatabase().getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute("create table t as select i as id, i % 3 as a from generate_series(1, 3000) i");
            List<Integer> all = new ArrayList<>();
            for (int first = 1; first <= 3000; first += 20) {
                all.addAll(ids(statement, sql, first, first + 19));
            }
            assertThat(all).hasSize(3000).doesNotHaveDuplicates();
            assertThat(ids(statement, sql, 0, 20)).hasSize(20);
            assertThat(ids(statement, sql, 10, 9)).isEmpty();
        }
    }

    private static List<Integer> ids(Statement statement, String sql, int first, int last) throws SQLException {
        String bound = sql.replace("#{startRow}", String.valueOf(first)).replace("#{endRow}", String.valueOf(last));
        List<Integer> result = new ArrayList<>();
        try (ResultSet rows = statement.executeQuery(bound)) {
            while (rows.next()) {
                result.add(rows.getInt("id"));
            }
        }
        return result;
    }
}
