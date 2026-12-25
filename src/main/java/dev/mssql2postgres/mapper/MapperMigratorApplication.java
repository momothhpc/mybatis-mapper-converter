package dev.mssql2postgres.mapper;

import dev.mssql2postgres.mapper.cli.ConvertCommand;
import dev.mssql2postgres.mapper.cli.ScanCommand;
import dev.mssql2postgres.mapper.menu.ConsoleWindow;
import dev.mssql2postgres.mapper.menu.MainMenu;
import dev.mssql2postgres.mapper.menu.MenuInput;
import dev.mssql2postgres.mapper.menu.SettingsStore;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/** Without arguments the tool opens its menu; the commands are for scripts. */
@Command(
        name = "mapper-mssql-2-postgres",
        description = "Rewrites MyBatis XML mappers from SQL Server to PostgreSQL. Without a command it opens a menu.",
        subcommands = {ScanCommand.class, ConvertCommand.class},
        mixinStandardHelpOptions = true)
public final class MapperMigratorApplication {

    private MapperMigratorApplication() {}

    public static void main(String[] args) throws IOException {
        if (args.length == 0 && ConsoleWindow.isMissing()) {
            ConsoleWindow.openWithMenu();
            return;
        }
        PrintStream console = ConsoleWindow.utf8Output();
        System.setOut(console);
        if (args.length == 0) {
            new MainMenu(new MenuInput(ConsoleWindow.input(), console), console, SettingsStore.inUserHome()).run();
            return;
        }
        CommandLine commandLine = new CommandLine(new MapperMigratorApplication());
        commandLine.setErr(new PrintWriter(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));
        commandLine.setExecutionExceptionHandler((exception, command, result) -> {
            command.getErr().println("Error: " + exception.getMessage());
            return command.getCommandSpec().exitCodeOnExecutionException();
        });
        System.exit(commandLine.execute(args));
    }
}
