package dev.mssql2postgres.mapper.cli;

import dev.mssql2postgres.mapper.run.ConversionRun;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;

@Command(name = "scan", description = "Report what would change. No source file is touched.")
public final class ScanCommand implements Callable<Integer> {

    @Mixin
    private RunArguments arguments;

    @Override
    public Integer call() throws Exception {
        new ConversionRun(arguments.toOptions(), System.out).scan();
        return 0;
    }
}
