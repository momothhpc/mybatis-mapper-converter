package dev.mssql2postgres.mapper.report;

import dev.mssql2postgres.mapper.convert.Finding;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** findings.csv, for filtering in Excel. */
public final class CsvReport {

    private static final String BYTE_ORDER_MARK = "\uFEFF";

    private CsvReport() {}

    public static void write(ConversionReport report, Path file) throws IOException {
        String rows = report.findings().stream().map(CsvReport::row).collect(Collectors.joining("\n"));
        String header = "level,rule,file,line,statement,before,after,advice\n";
        Files.writeString(file, BYTE_ORDER_MARK + header + rows + "\n", StandardCharsets.UTF_8);
    }

    private static String row(Finding finding) {
        return Stream.of(
                        finding.level().name(),
                        finding.rule(),
                        finding.file(),
                        String.valueOf(finding.line()),
                        finding.statement(),
                        finding.before(),
                        finding.after(),
                        finding.advice())
                .map(CsvReport::cell)
                .collect(Collectors.joining(","));
    }

    /** A leading apostrophe keeps Excel from running cells such as "=1" or "-sum(...)" as formulas. */
    private static String cell(String value) {
        if (value == null) {
            return "";
        }
        String safe = !value.isEmpty() && "=+-@".indexOf(value.charAt(0)) >= 0 ? "'" + value : value;
        return '"' + safe.replace("\"", "\"\"") + '"';
    }
}
