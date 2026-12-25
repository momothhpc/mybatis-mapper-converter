package dev.mssql2postgres.mapper.cli;

import dev.mssql2postgres.mapper.database.DatabaseType;
import dev.mssql2postgres.mapper.run.RunOptions;
import java.nio.file.Path;
import java.util.List;
import picocli.CommandLine.Option;

/** Command line options shared by scan and convert. */
final class RunArguments {

    @Option(
            names = "--from",
            defaultValue = "SQL_SERVER",
            description = "Database the mappers are written for: ${COMPLETION-CANDIDATES}. Default: ${DEFAULT-VALUE}.")
    private DatabaseType from;

    @Option(
            names = "--to",
            defaultValue = "POSTGRESQL",
            description = "Database to rewrite them for: ${COMPLETION-CANDIDATES}. Default: ${DEFAULT-VALUE}.")
    private DatabaseType to;

    @Option(names = "--source", required = true, description = "Module source folder; repeat for several modules.")
    private List<Path> sources;

    @Option(
            names = "--out",
            defaultValue = "reports",
            description = "Folder for reports; each run gets its own subfolder. Default: ${DEFAULT-VALUE}.")
    private Path out;

    @Option(names = "--config", description = "Rules file that replaces the bundled conversion.yml.")
    private Path config;

    @Option(
            names = "--schema",
            description =
                    "V1__tables.sql made by the data tool; repeat for several modules. Also checks columns and types.")
    private List<Path> schemas = List.of();

    @Option(names = "--skip-check", description = "Do not start PostgreSQL to check the converted statements.")
    private boolean skipCheck;

    RunOptions toOptions() {
        return new RunOptions(from, to, sources, out, config, schemas, skipCheck);
    }
}
