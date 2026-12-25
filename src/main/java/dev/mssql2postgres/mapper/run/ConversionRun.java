package dev.mssql2postgres.mapper.run;

import dev.mssql2postgres.mapper.check.CheckResult;
import dev.mssql2postgres.mapper.check.PostgresChecker;
import dev.mssql2postgres.mapper.config.ConversionConfig;
import dev.mssql2postgres.mapper.config.ConversionConfigLoader;
import dev.mssql2postgres.mapper.convert.ConvertedMapper;
import dev.mssql2postgres.mapper.convert.Finding;
import dev.mssql2postgres.mapper.convert.Level;
import dev.mssql2postgres.mapper.convert.MapperConverter;
import dev.mssql2postgres.mapper.database.DatabaseConversion;
import dev.mssql2postgres.mapper.performance.SlowQueries;
import dev.mssql2postgres.mapper.performance.SlowQueryFinder;
import dev.mssql2postgres.mapper.project.GitGuard;
import dev.mssql2postgres.mapper.project.JavaCallers;
import dev.mssql2postgres.mapper.project.ProjectLineFinding;
import dev.mssql2postgres.mapper.project.SourceProject;
import dev.mssql2postgres.mapper.render.StatementRenderer;
import dev.mssql2postgres.mapper.report.ConversionReport;
import dev.mssql2postgres.mapper.report.CsvReport;
import dev.mssql2postgres.mapper.report.HtmlReport;
import dev.mssql2postgres.mapper.report.IndexScript;
import dev.mssql2postgres.mapper.xml.MapperDocument;
import dev.mssql2postgres.mapper.xml.MapperXmlParser;
import dev.mssql2postgres.mapper.xml.XmlElement;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

/** Reads the modules, converts in memory, checks, reports, and writes the mappers only when asked to. */
public final class ConversionRun {

    private static final DateTimeFormatter FOLDER_NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final RunOptions options;
    private final PrintStream console;

    public ConversionRun(RunOptions options, PrintStream console) {
        this.options = options;
        this.console = console;
    }

    /** Reports only. */
    public RunResult scan() throws IOException, SQLException, InterruptedException {
        return execute(false, false, fileCount -> false);
    }

    /**
     * @param force write even when a mapper has uncommitted changes
     * @param approval asked with the number of files right before they are written; false makes this a scan
     */
    public RunResult convert(boolean force, IntPredicate approval)
            throws IOException, SQLException, InterruptedException {
        return execute(true, force, approval);
    }

    /** Converts the mappers in place without a check or a report. The caller makes sure that this can be undone. */
    public void rewrite() throws IOException {
        DatabaseConversion.require(options.from(), options.to());
        MapperConverter converter = new MapperConverter(ConversionConfigLoader.load(options.config()));
        for (Path source : options.sources()) {
            console.println("Đang convert " + source);
            Map<Path, ConvertedMapper> converted = new LinkedHashMap<>();
            new SourceProject(source)
                    .mappers()
                    .forEach((file, document) -> converted.put(file, converter.convert(document)));
            write(converted);
        }
    }

    private static void write(Map<Path, ConvertedMapper> mappers) throws IOException {
        for (Path file : changedFiles(mappers)) {
            Files.writeString(file, mappers.get(file).convertedText(), StandardCharsets.UTF_8);
        }
    }

    private RunResult execute(boolean write, boolean force, IntPredicate approval)
            throws IOException, SQLException, InterruptedException {
        DatabaseConversion.require(options.from(), options.to());
        ConversionConfig config = ConversionConfigLoader.load(options.config());
        MapperConverter converter = new MapperConverter(config);
        Map<Path, ConvertedMapper> converted = new LinkedHashMap<>();
        List<ProjectLineFinding> projectLines = new ArrayList<>();
        List<String> sources = new ArrayList<>();
        List<String> javaSources = new ArrayList<>();
        for (Path source : options.sources()) {
            console.println("Đang đọc " + source);
            SourceProject project = new SourceProject(source);
            Map<Path, ConvertedMapper> ofProject = new LinkedHashMap<>();
            project.mappers().forEach((file, document) -> ofProject.put(file, converter.convert(document)));
            if (write && !force) {
                List<Path> changed = changedFiles(ofProject);
                if (!changed.isEmpty()) {
                    GitGuard.requireCommitted(project.root(), changed);
                }
            }
            converted.putAll(ofProject);
            javaSources.addAll(project.javaSources());
            projectLines.addAll(project.linesToChange(config.projectLines()));
            sources.add(project.root().getFileName().toString());
        }

        List<MapperDocument> documents = converted.values().stream()
                .map(mapper -> MapperXmlParser.parse(mapper.original().name(), mapper.convertedText()))
                .toList();
        StatementRenderer renderer = new StatementRenderer(documents, config.checkSubstitutions());
        JavaCallers callers = new JavaCallers(javaSources, config.pagedParameter());
        console.println("Đang tìm câu dễ chậm");
        SlowQueries slowQueries = new SlowQueryFinder(config, renderer, callers).find(documents);
        List<CheckResult> checks = new ArrayList<>();
        String serverVersion = options.skipCheck() ? null : check(documents, renderer, callers, checks);

        List<Path> changed = changedFiles(converted);
        boolean written = write && !changed.isEmpty() && approval.test(changed.size());
        if (written) {
            write(converted);
        }
        List<Finding> findings = new ArrayList<>();
        converted.values().forEach(mapper -> findings.addAll(mapper.findings()));
        findings.addAll(slowQueries.findings());
        ConversionReport report = new ConversionReport(
                sources,
                written,
                converted.size(),
                changed.size(),
                findings,
                slowQueries.searchedColumns(),
                checks,
                serverVersion,
                projectLines);
        return new RunResult(written, writeReport(report));
    }

    private static List<Path> changedFiles(Map<Path, ConvertedMapper> mappers) {
        return mappers.entrySet().stream()
                .filter(entry -> entry.getValue().changed())
                .map(Map.Entry::getKey)
                .toList();
    }

    private String check(
            List<MapperDocument> documents, StatementRenderer renderer, JavaCallers callers, List<CheckResult> results)
            throws IOException, SQLException {
        console.println("Đang bật PostgreSQL tạm để kiểm câu SQL");
        try (PostgresChecker checker = new PostgresChecker(schema())) {
            for (MapperDocument document : documents) {
                for (XmlElement element : document.sqlElements()) {
                    if (!element.name().equals("sql")) {
                        CheckResult result = checker.check(renderer, document, element);
                        boolean unused = result.message() != null
                                && !callers.mayBeUsed(document.namespace(), result.statement());
                        results.add(unused ? result.asUnused() : result);
                    }
                }
            }
            return checker.serverVersion();
        }
    }

    private String schema() throws IOException {
        if (options.schemas().isEmpty()) {
            return null;
        }
        StringBuilder result = new StringBuilder();
        for (Path file : options.schemas()) {
            result.append(Files.readString(file)).append('\n');
        }
        return result.toString();
    }

    private Path writeReport(ConversionReport report) throws IOException {
        Path folder = options.out().resolve(LocalDateTime.now().format(FOLDER_NAME));
        Files.createDirectories(folder);
        Path page = folder.resolve("report.html").toAbsolutePath();
        HtmlReport.write(report, page);
        CsvReport.write(report, folder.resolve("findings.csv"));
        if (!report.searchedColumns().isEmpty()) {
            IndexScript.write(report.searchedColumns(), folder.resolve(IndexScript.FILE_NAME));
        }
        console.println();
        console.printf(
                "Mapper: %d, %s: %d%n",
                report.mapperCount(), report.written() ? "đã sửa" : "cần sửa", report.changedMapperCount());
        console.printf(
                "Số chỗ: %d tự sửa, %d cần xem lại, %d sửa tay, %d dễ chậm%n",
                report.count(Level.AUTO),
                report.count(Level.CHECK),
                report.count(Level.MANUAL),
                report.count(Level.SLOW));
        if (report.serverVersion() != null) {
            console.printf(
                    "PostgreSQL %s: %d câu, %d lỗi cú pháp, %d lỗi kiểu hoặc cột; %d câu lỗi không thấy code Java gọi%n",
                    report.serverVersion(),
                    report.checks().size(),
                    report.count(CheckResult.Status.SYNTAX_ERROR),
                    report.count(CheckResult.Status.SCHEMA_ERROR),
                    report.checks().stream().filter(CheckResult::unused).count());
        }
        console.println("Báo cáo: " + page);
        return page;
    }
}
