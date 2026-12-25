package dev.mssql2postgres.mapper.cli;

import dev.mssql2postgres.mapper.run.ConversionRun;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;

@Command(name = "convert", description = "Rewrite the mappers in place and report.")
public final class ConvertCommand implements Callable<Integer> {

    @Mixin
    private RunArguments arguments;

    @Option(names = "--force", description = "Write even when the mappers have uncommitted changes.")
    private boolean force;

    @Override
    public Integer call() throws Exception {
        new ConversionRun(arguments.toOptions(), System.out).convert(force, fileCount -> true);
        return 0;
    }
}
