package dev.mssql2postgres.mapper.project;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Runs git in one folder. */
public final class GitRepository {

    /** @param output standard output; what git wrote to standard error when it failed */
    public record Answer(boolean succeeded, String output) {}

    private final Path folder;

    public GitRepository(Path folder) {
        this.folder = folder;
    }

    public Path folder() {
        return folder;
    }

    public Answer attempt(Collection<String> arguments) throws IOException, InterruptedException {
        // Without core.quotePath=false git writes accented letters in file names as octal codes.
        List<String> command = new ArrayList<>(List.of("git", "-c", "core.quotePath=false", "-C", folder.toString()));
        command.addAll(arguments);
        Process process = new ProcessBuilder(command).start();
        // Warnings, for example about line endings, must not get mixed into an answer such as a commit id.
        CompletableFuture<String> errors = CompletableFuture.supplyAsync(() -> read(process.getErrorStream()));
        String output = read(process.getInputStream());
        String problem = errors.join();
        boolean succeeded = process.waitFor() == 0;
        return new Answer(succeeded, succeeded || problem.isEmpty() ? output : problem);
    }

    public Answer attempt(String... arguments) throws IOException, InterruptedException {
        return attempt(List.of(arguments));
    }

    /** The output of a command that must succeed. */
    public String run(String... arguments) throws IOException, InterruptedException {
        Answer answer = attempt(arguments);
        if (!answer.succeeded()) {
            throw new IllegalStateException("git " + arguments[0] + " không chạy được: " + answer.output());
        }
        return answer.output();
    }

    /** The output of a command that must succeed, without empty lines. */
    public List<String> lines(String... arguments) throws IOException, InterruptedException {
        return run(arguments).lines().filter(line -> !line.isBlank()).toList();
    }

    /** The checked out branch; empty when the folder is not in git or no branch is checked out. */
    public String currentBranch() throws IOException, InterruptedException {
        Answer answer = attempt("branch", "--show-current");
        return answer.succeeded() ? answer.output() : "";
    }

    private static String read(InputStream stream) {
        try {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).stripTrailing();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
