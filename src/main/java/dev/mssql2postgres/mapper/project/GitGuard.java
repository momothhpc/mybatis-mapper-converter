package dev.mssql2postgres.mapper.project;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Makes sure that git can undo a conversion. */
public final class GitGuard {

    private record Answer(int exitCode, String output) {}

    private GitGuard() {}

    /** Throws when the folder is not in git or one of the files has uncommitted changes. */
    public static void requireCommitted(Path folder, Collection<Path> files) throws IOException, InterruptedException {
        List<String> arguments = new ArrayList<>(List.of("status", "--porcelain", "--ignored", "--"));
        files.forEach(file -> arguments.add(folder.relativize(file).toString()));
        Answer answer = git(folder, arguments);
        if (answer.exitCode() != 0) {
            throw new IllegalStateException("git không kiểm được " + folder + ": " + answer.output());
        }
        if (!answer.output().isEmpty()) {
            throw new IllegalStateException(
                    "Các mapper này còn thay đổi chưa commit nên tool không sửa. Commit rồi chạy lại:\n"
                            + answer.output());
        }
    }

    /** The checked out branch; empty when the folder is not in git or no branch is checked out. */
    public static String currentBranch(Path folder) throws IOException, InterruptedException {
        Answer answer = git(folder, List.of("branch", "--show-current"));
        return answer.exitCode() == 0 ? answer.output() : "";
    }

    /** Creates a branch at the current commit and switches to it; uncommitted changes stay in the folder. */
    public static void createBranch(Path folder, String name) throws IOException, InterruptedException {
        Answer answer = git(folder, List.of("switch", "--create", name));
        if (answer.exitCode() != 0) {
            throw new IllegalStateException("git không tạo được nhánh " + name + ": " + answer.output());
        }
    }

    /** Without core.quotePath=false git writes accented letters in file names as octal codes. */
    private static Answer git(Path folder, List<String> arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("git", "-c", "core.quotePath=false", "-C", folder.toString()));
        command.addAll(arguments);
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        return new Answer(process.waitFor(), output);
    }
}
