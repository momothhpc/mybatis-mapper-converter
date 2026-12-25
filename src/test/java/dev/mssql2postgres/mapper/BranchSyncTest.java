package dev.mssql2postgres.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;

import com.sun.jna.Native;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;
import dev.mssql2postgres.mapper.database.DatabaseType;
import dev.mssql2postgres.mapper.project.GitRepository;
import dev.mssql2postgres.mapper.run.ConversionRun;
import dev.mssql2postgres.mapper.run.RunOptions;
import dev.mssql2postgres.mapper.sync.BranchSync;
import dev.mssql2postgres.mapper.sync.MergeConflict;
import dev.mssql2postgres.mapper.sync.SyncPlan;
import dev.mssql2postgres.mapper.sync.SyncResult;
import dev.mssql2postgres.mapper.sync.SyncResult.Outcome;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class BranchSyncTest {

    private static final String FILE = "Kho hàng/AMapper.xml";

    @TempDir
    private Path temporary;

    private Path project;
    private Path converted;
    private GitRepository source;
    private GitRepository target;

    @BeforeEach
    void createProject() throws Exception {
        project = Files.createDirectories(temporary.resolve("shop"));
        converted = temporary.resolve("shop-pg");
        source = new GitRepository(project);
        target = new GitRepository(converted);
        source.run("init", "--quiet", "--initial-branch=main");
        source.run("config", "user.name", "t");
        source.run("config", "user.email", "t@example.com");
        source.run("config", "core.autocrlf", "true");
        save(source, "isnull(a, 0)", "isnull(b, 0)");
    }

    /** Commits a mapper with one select per expression; the comments keep the statements apart for git. */
    private static void save(GitRepository repository, String... expressions) throws Exception {
        StringBuilder text = new StringBuilder("<mapper namespace=\"A\">\n");
        for (int i = 0; i < expressions.length; i++) {
            text.append("<select id=\"q%d\">\nselect %s\nfrom t\n</select>\n".formatted(i + 1, expressions[i]));
            text.append("<!-- 1 -->\n<!-- 2 -->\n<!-- 3 -->\n");
        }
        Path file = repository.folder().resolve(FILE);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text.append("</mapper>\n"));
        repository.run("add", ".");
        repository.run("commit", "--quiet", "--message", "change");
    }

    private BranchSync sync(String branch) throws Exception {
        BranchSync sync = new BranchSync(project, new SyncPlan(branch, "pg", converted.toString()));
        sync.check();
        return sync;
    }

    private SyncResult run() throws Exception {
        return sync("main").run(BranchSyncTest::rewrite);
    }

    private static void rewrite(Path folder) throws IOException {
        RunOptions options = new RunOptions(
                DatabaseType.SQL_SERVER, DatabaseType.POSTGRESQL, List.of(folder), null, null, List.of(), true);
        new ConversionRun(options, new PrintStream(OutputStream.nullOutputStream())).rewrite();
    }

    private String convertedText() throws IOException {
        return Files.readString(converted.resolve(FILE));
    }

    @Test
    void keepsManualChangesAndConvertsNewCode() throws Exception {
        assertThat(run().outcome()).isEqualTo(Outcome.CREATED);
        assertThat(convertedText()).contains("COALESCE(a, 0)", "COALESCE(b, 0)");
        save(target, "COALESCE(a, 0) /* by hand */", "COALESCE(b, 0)");
        assertThat(run().outcome()).isEqualTo(Outcome.UP_TO_DATE);

        save(source, "isnull(a, 0)", "isnull(b, 1)", "isnull(c, 0)");
        assertThat(run().outcome()).isEqualTo(Outcome.MERGED);
        assertThat(convertedText())
                .contains("COALESCE(a, 0) /* by hand */", "COALESCE(b, 1)", "COALESCE(c, 0)")
                .doesNotContain("isnull");
        assertThat(target.currentBranch()).isEqualTo("pg");
        assertThat(source.currentBranch()).isEqualTo("main");
        assertThat(source.run("status", "--porcelain")).isEmpty();
        assertThat(Files.readString(project.resolve(FILE))).contains("isnull(c, 0)");
    }

    @Test
    void listsTheStatementsInConflictUntilTheyAreCommitted() throws Exception {
        run();
        save(target, "a", "COALESCE(b, 0)");
        save(source, "isnull(a, 1)", "isnull(b, 0)");
        SyncResult result = run();
        assertThat(result.outcome()).isEqualTo(Outcome.CONFLICTS);
        assertThat(result.conflicts()).containsExactly(new MergeConflict(FILE, 3, "câu q1"));
        assertThat(run().outcome()).isEqualTo(Outcome.STILL_IN_CONFLICT);

        Files.writeString(converted.resolve(FILE), "<mapper namespace=\"A\"/>");
        assertThat(run().conflicts().get(0).description()).contains("git add");
        target.run("add", ".");
        assertThatThrownBy(this::run).hasMessageContaining("chưa commit");
        target.run("commit", "--quiet", "--message", "solved");
        assertThat(run().outcome()).isEqualTo(Outcome.UP_TO_DATE);
    }

    @Test
    void reportsAFileThatOneSideDeleted() throws Exception {
        run();
        save(target, "a", "b");
        source.run("rm", "--quiet", FILE);
        source.run("commit", "--quiet", "--message", "delete");
        assertThat(run().conflicts())
                .singleElement()
                .satisfies(conflict -> assertThat(conflict.description()).contains("đã xóa"));
    }

    @Test
    void aFailedConversionChangesNoBranch() throws Exception {
        run();
        String before = source.run("for-each-ref", "--format=%(objectname)", "refs/heads/pg", "refs/heads/pg-auto");
        save(source, "isnull(a, 5)", "isnull(b, 0)");
        assertThatThrownBy(() -> sync("main").run(folder -> {
                    rewrite(folder);
                    throw new IOException("broken mapper");
                }))
                .hasMessage("broken mapper");
        assertThat(source.run("for-each-ref", "--format=%(objectname)", "refs/heads/pg", "refs/heads/pg-auto"))
                .isEqualTo(before);
        assertThat(target.currentBranch()).isEqualTo("pg");
        assertThat(target.run("status", "--porcelain")).isEmpty();
        assertThat(run().outcome()).isEqualTo(Outcome.MERGED);
    }

    @Test
    void countsCommitsThatAnotherSourceBranchLacks() throws Exception {
        source.run("branch", "old");
        save(source, "isnull(a, 1)", "isnull(b, 1)");
        run();
        assertThat(sync("main").commitsLeftOut()).isZero();
        assertThat(sync("old").commitsLeftOut()).isEqualTo(1);
    }

    @Test
    void refusesPlansThatCouldLoseWork() throws Exception {
        assertThatThrownBy(() -> sync("nowhere")).hasMessageContaining("Không có nhánh nowhere");
        assertThatThrownBy(() -> sync("pg-auto")).isInstanceOf(IllegalStateException.class);
        source.run("branch", "pg");
        assertThatThrownBy(() -> sync("main")).hasMessageContaining("không do mục này tạo ra");
        source.run("branch", "--delete", "pg");
        Files.writeString(Files.createDirectories(converted).resolve("notes.txt"), "mine");
        assertThatThrownBy(() -> sync("main")).hasMessageContaining("đã có dữ liệu");
        assertThatThrownBy(() -> new BranchSync(
                                project,
                                new SyncPlan("main", "pg", project.resolve("pg").toString()))
                        .check())
                .hasMessageContaining("nằm ngoài");
    }

    @Test
    void continuesOnAnotherMachineFromTheRemoteBranches() throws Exception {
        run();
        save(target, "a", "COALESCE(b, 0)");
        Path clone = temporary.resolve("clone");
        source.run("clone", "--quiet", project.toString(), clone.toString());
        project = clone;
        converted = temporary.resolve("clone-pg");
        GitRepository cloned = new GitRepository(clone);
        cloned.run("config", "user.name", "t");
        cloned.run("config", "user.email", "t@example.com");
        save(cloned, "isnull(a, 0)", "isnull(b, 7)");
        assertThat(run().outcome()).isEqualTo(Outcome.MERGED);
        assertThat(convertedText()).contains("select a\n".strip(), "COALESCE(b, 7)");
    }

    /** On Windows TEMP and typed paths can hold short names such as TRUONG~1, while git answers with full names. */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void acceptsAShortNameForTheSameFolder() throws Exception {
        Path parent = Files.createDirectories(temporary.resolve("truong.hieu.huan"));
        Path shortParent = shortName(parent);
        assumeThat(shortParent).as("short names are switched off on this drive").isNotEqualTo(parent);
        converted = parent.resolve("shop-pg");
        run();
        converted = shortParent.resolve("shop-pg");
        assertThat(run().outcome()).isEqualTo(Outcome.UP_TO_DATE);

        Path inside = Files.createDirectories(project.resolve("truong.hieu.huan"));
        converted = shortName(inside).resolve("pg");
        assertThatThrownBy(() -> sync("main")).hasMessageContaining("nằm ngoài");
    }

    private static Path shortName(Path folder) {
        char[] buffer = new char[1024];
        int length = Native.load("kernel32", ShortNames.class, W32APIOptions.UNICODE_OPTIONS)
                .GetShortPathName(folder.toString(), buffer, buffer.length);
        return Path.of(new String(buffer, 0, length));
    }

    private interface ShortNames extends StdCallLibrary {
        int GetShortPathName(String name, char[] buffer, int length);
    }

    @Test
    void recreatesAFolderThatTheUserDeleted() throws Exception {
        run();
        try (var files = Files.walk(converted)) {
            for (Path file : files.sorted((a, b) -> b.compareTo(a)).toList()) {
                file.toFile().setWritable(true);
                Files.delete(file);
            }
        }
        assertThat(run().outcome()).isEqualTo(Outcome.UP_TO_DATE);
        assertThat(convertedText()).contains("COALESCE(a, 0)");
    }
}
