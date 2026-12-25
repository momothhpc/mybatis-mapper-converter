package dev.mssql2postgres.mapper.report;

import dev.mssql2postgres.mapper.check.CheckResult;
import dev.mssql2postgres.mapper.check.CheckResult.Status;
import dev.mssql2postgres.mapper.convert.Finding;
import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.performance.SearchedColumn;
import dev.mssql2postgres.mapper.project.ProjectLineFinding;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** report.html: one self-contained page. */
public final class HtmlReport {

    private static final String TEMPLATE = "/report-template.html";

    private HtmlReport() {}

    public static void write(ConversionReport report, Path file) throws IOException {
        String template;
        try (InputStream in = HtmlReport.class.getResourceAsStream(TEMPLATE)) {
            template = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String page = template.replace("{{sources}}", escape(String.join(", ", report.sources())))
                .replace("{{mode}}", report.written() ? "Đã ghi vào source" : "Chỉ xem, chưa sửa file nào")
                .replace("{{cards}}", cards(report))
                .replace("{{rules}}", rules(report))
                .replace("{{checks}}", checks(report))
                .replace("{{project}}", projectLines(report.projectLines()))
                .replace("{{manual}}", findings(report, Level.MANUAL))
                .replace("{{slow}}", findings(report, Level.SLOW))
                .replace("{{searched}}", searchedColumns(report.searchedColumns()))
                .replace("{{check}}", findings(report, Level.CHECK))
                .replace("{{auto}}", findings(report, Level.AUTO));
        Files.writeString(file, page, StandardCharsets.UTF_8);
    }

    private static String cards(ConversionReport report) {
        String checked = report.serverVersion() == null
                ? card("-", "Chưa kiểm cú pháp", "")
                : card(
                        (report.checks().size() - report.count(Status.SYNTAX_ERROR) - report.count(Status.SCHEMA_ERROR))
                                + " / " + report.checks().size(),
                        "câu PostgreSQL " + escape(report.serverVersion()) + " chấp nhận",
                        "ok");
        return card(report.changedMapperCount() + " / " + report.mapperCount(), "mapper có thay đổi", "")
                + card(String.valueOf(report.count(Level.AUTO)), "chỗ tự sửa", "auto")
                + card(String.valueOf(report.count(Level.CHECK)), "chỗ cần xem lại", "check")
                + card(String.valueOf(report.count(Level.MANUAL)), "chỗ sửa tay", "manual")
                + card(String.valueOf(report.count(Level.SLOW)), "chỗ dễ chậm", "check")
                + checked;
    }

    private static String card(String value, String label, String style) {
        return "<div class=\"card " + style + "\"><b>" + value + "</b><span>" + label + "</span></div>";
    }

    private static String rules(ConversionReport report) {
        Map<String, List<Finding>> byRule = report.findings().stream()
                .collect(Collectors.groupingBy(Finding::rule, TreeMap::new, Collectors.toList()));
        return byRule.entrySet().stream()
                .map(entry -> "<tr><td>" + escape(entry.getKey()) + "</td>"
                        + number(entry.getValue(), Level.AUTO)
                        + number(entry.getValue(), Level.CHECK)
                        + number(entry.getValue(), Level.MANUAL)
                        + number(entry.getValue(), Level.SLOW) + "</tr>")
                .collect(Collectors.joining());
    }

    private static String number(List<Finding> findings, Level level) {
        long count =
                findings.stream().filter(finding -> finding.level() == level).count();
        return "<td class=\"num\">" + (count == 0 ? "" : count) + "</td>";
    }

    private static String checks(ConversionReport report) {
        String rows = report.checks().stream()
                .filter(check -> check.message() != null)
                .sorted(Comparator.comparing(CheckResult::unused))
                .map(HtmlReport::checkRow)
                .collect(Collectors.joining());
        return rows.isEmpty() ? "<tr><td colspan=\"4\">Không có câu nào bị từ chối.</td></tr>" : rows;
    }

    private static String checkRow(CheckResult check) {
        return "<tr>" + place(check.file(), check.line(), check.statement())
                + "<td>" + (check.status() == Status.SYNTAX_ERROR ? "Cú pháp" : "Kiểu / cột")
                + (check.unused() ? "<br><small>Không thấy code Java gọi</small>" : "") + "</td><td>"
                + escape(check.message()) + "</td><td><code>" + escape(check.sql()) + "</code></td></tr>";
    }

    private static String projectLines(List<ProjectLineFinding> lines) {
        String rows = lines.stream()
                .map(line ->
                        "<tr>" + place(line.file(), line.line(), null) + "<td>" + escape(line.advice()) + "</td></tr>")
                .collect(Collectors.joining());
        return rows.isEmpty() ? "<tr><td colspan=\"2\">Không có.</td></tr>" : rows;
    }

    private static String findings(ConversionReport report, Level level) {
        return report.findings().stream()
                .filter(finding -> finding.level() == level)
                .map(finding -> "<tr>" + place(finding.file(), finding.line(), finding.statement()) + "<td>"
                        + escape(finding.rule()) + "</td><td><code>" + escape(finding.before()) + "</code>"
                        + (finding.after() == null
                                ? ""
                                : "<code class=\"after\">" + escape(finding.after()) + "</code>")
                        + "</td><td>" + (finding.advice() == null ? "" : escape(finding.advice())) + "</td></tr>")
                .collect(Collectors.joining());
    }

    private static String searchedColumns(List<SearchedColumn> columns) {
        String rows = columns.stream()
                .map(column -> "<tr><td title=\"\">" + escape(column.table() + "." + column.column())
                        + "</td><td class=\"num\">" + column.statements().size() + "</td><td>"
                        + escape(String.join(", ", column.statements())) + "</td></tr>")
                .collect(Collectors.joining());
        return rows.isEmpty() ? "<tr><td colspan=\"3\">Không có.</td></tr>" : rows;
    }

    private static String place(String file, int line, String statement) {
        String name = file.substring(file.lastIndexOf('/') + 1);
        return "<td title=\"" + escape(file) + "\">" + escape(name) + ":" + line
                + (statement == null ? "" : "<br><small>" + escape(statement) + "</small>") + "</td>";
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
