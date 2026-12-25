package dev.mssql2postgres.mapper.project;

import dev.mssql2postgres.mapper.project.GitRepository.Answer;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Makes sure that git can undo a conversion. */
public final class GitGuard {

    private GitGuard() {}

    /** Throws when the folder is not in git or one of the files has uncommitted changes. */
    public static void requireCommitted(Path folder, Collection<Path> files) throws IOException, InterruptedException {
        List<String> arguments = new ArrayList<>(List.of("status", "--porcelain", "--ignored", "--"));
        files.forEach(file -> arguments.add(folder.relativize(file).toString()));
        Answer answer = new GitRepository(folder).attempt(arguments);
        if (!answer.succeeded()) {
            throw new IllegalStateException("git không kiểm được " + folder + ": " + answer.output());
        }
        if (!answer.output().isEmpty()) {
            throw new IllegalStateException(
                    "Các mapper này còn thay đổi chưa commit nên tool không sửa. Commit rồi chạy lại:\n"
                            + answer.output());
        }
    }

    /** Creates a branch at the current commit and switches to it; uncommitted changes stay in the folder. */
    public static void createBranch(Path folder, String name) throws IOException, InterruptedException {
        Answer answer = new GitRepository(folder).attempt("switch", "--create", name);
        if (!answer.succeeded()) {
            throw new IllegalStateException("git không tạo được nhánh " + name + ": " + answer.output());
        }
    }
}
