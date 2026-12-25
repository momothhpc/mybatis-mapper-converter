package dev.mssql2postgres.mapper.sync;

import dev.mssql2postgres.mapper.project.GitRepository;
import dev.mssql2postgres.mapper.project.GitRepository.Answer;
import dev.mssql2postgres.mapper.sync.SyncResult.Outcome;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Brings new code from the branch of the old database into the branch of the new one.
 *
 * <p>The source is converted from scratch every time and committed to {@link SyncPlan#autoBranch()}; that branch is then
 * merged into the target. Git sees converted code on both sides, so only statements that were changed by hand and in the
 * source conflict. All of it happens in a worktree: the folder the user works in is never switched or changed.
 */
public final class BranchSync {

    /** Rewrites the mappers of the project in the given folder. */
    @FunctionalInterface
    public interface Conversion {
        void rewrite(Path project) throws IOException;
    }

    private static final String HEADS = "refs/heads/";

    private final GitRepository working;
    private final SyncPlan plan;
    private final Path folder;
    private final Path pathInRepository;

    public BranchSync(Path project, SyncPlan plan) throws IOException, InterruptedException {
        this.working = new GitRepository(project);
        this.plan = plan;
        this.folder = Path.of(plan.folder()).toAbsolutePath().normalize();
        this.pathInRepository = Path.of(working.run("rev-parse", "--show-prefix"));
    }

    /** The folder of the project on the target branch. */
    public Path convertedProject() {
        return folder.resolve(pathInRepository).normalize();
    }

    /** Throws with an explanation when the plan does not fit the repository. Changes nothing. */
    public void check() throws IOException, InterruptedException {
        String target = plan.target();
        if (!working.attempt("check-ref-format", "--branch", target).succeeded()) {
            throw new IllegalStateException("Tên nhánh không hợp lệ: " + target);
        }
        if (localCommit(plan.source()) == null) {
            throw new IllegalStateException("Không có nhánh " + plan.source() + " trên máy này.");
        }
        if (Set.of(target, plan.autoBranch()).contains(plan.source())) {
            throw new IllegalStateException("Nhánh nguồn và nhánh đích phải khác nhau.");
        }
        if (commit(target) != null && commit(plan.autoBranch()) == null) {
            throw new IllegalStateException("Nhánh " + target
                    + " đã có sẵn nhưng không do mục này tạo ra, nên không merge an toàn được. Chọn tên khác.");
        }
        Path repository = Path.of(working.run("rev-parse", "--show-toplevel")).normalize();
        if (isInside(folder, repository)) {
            throw new IllegalStateException("Folder riêng phải nằm ngoài " + repository + ".");
        }
        Map<Path, String> worktrees = worktrees();
        for (Map.Entry<Path, String> worktree : worktrees.entrySet()) {
            if (worktree.getValue().equals(HEADS + target) && !isSameFolder(worktree.getKey(), folder)) {
                throw new IllegalStateException("Nhánh " + target + " đang mở ở " + worktree.getKey()
                        + ". Chọn folder đó, hoặc chuyển nó sang nhánh khác.");
            }
        }
        if (Files.exists(folder) && !isWorktree() && !isEmptyFolder()) {
            throw new IllegalStateException(folder + " đã có dữ liệu và không phải folder của mục này.");
        }
    }

    /** Commits of the last run that the source does not have, for example because another branch was chosen. */
    public int commitsLeftOut() throws IOException, InterruptedException {
        String auto = commit(plan.autoBranch());
        if (auto == null) {
            return 0;
        }
        // The source is the last parent of every commit that this class makes.
        List<String> parents =
                List.of(working.run("show", "--no-patch", "--format=%P", auto).split(" "));
        return Integer.parseInt(
                working.run("rev-list", "--count", parents.get(parents.size() - 1), "^" + localCommit(plan.source())));
    }

    /** Call {@link #check()} first. A failure leaves both branches where they were. */
    public SyncResult run(Conversion conversion) throws IOException, InterruptedException {
        GitRepository converted = new GitRepository(folder);
        boolean opened = Files.exists(folder) && isWorktree();
        if (opened) {
            if (converted
                    .attempt("rev-parse", "--quiet", "--verify", "MERGE_HEAD")
                    .succeeded()) {
                return unfinishedMerge(converted);
            }
            List<String> changes = converted.lines("status", "--porcelain", "--untracked-files=no");
            if (!changes.isEmpty()) {
                throw new IllegalStateException(
                        folder + " còn thay đổi chưa commit. Commit rồi chạy lại:\n" + String.join("\n", changes));
            }
        }
        adoptRemoteBranch(plan.autoBranch());
        adoptRemoteBranch(plan.target());
        String source = localCommit(plan.source());
        String previous = localCommit(plan.autoBranch());
        if (opened) {
            converted.run("switch", "--quiet", "--detach", source);
        } else {
            // --force: the folder may still be registered after the user deleted it.
            working.run("worktree", "add", "--quiet", "--force", "--detach", folder.toString(), source);
        }

        String current;
        try {
            conversion.rewrite(convertedProject());
            converted.run("add", "--update");
            current = commitConverted(converted, source, previous);
            converted.run("switch", "--quiet", "--detach", current);
            converted.run("update-ref", HEADS + plan.autoBranch(), current);
        } catch (IOException | InterruptedException | RuntimeException e) {
            // The folder was clean, so only the unfinished conversion is lost.
            converted.attempt("reset", "--quiet", "--hard");
            converted.attempt("switch", "--quiet", plan.target());
            throw e;
        }
        if (localCommit(plan.target()) == null) {
            converted.run("switch", "--quiet", "--create", plan.target());
            return new SyncResult(Outcome.CREATED, List.of());
        }
        converted.run("switch", "--quiet", plan.target());
        return merge(converted, current);
    }

    /** The new commit, or the previous one when the source has nothing new. */
    private String commitConverted(GitRepository converted, String source, String previous)
            throws IOException, InterruptedException {
        String tree = converted.run("write-tree");
        List<String> command = new ArrayList<>(List.of("commit-tree", tree));
        if (previous != null) {
            boolean sameCode = tree.equals(working.run("rev-parse", previous + "^{tree}"));
            if (sameCode && isAncestor(source, previous)) {
                return previous;
            }
            command.addAll(List.of("-p", previous));
        }
        command.addAll(List.of("-p", source, "-m", "Convert the mappers of " + plan.source()));
        return converted.run(command.toArray(String[]::new));
    }

    private SyncResult merge(GitRepository converted, String current) throws IOException, InterruptedException {
        if (isAncestor(current, HEADS + plan.target())) {
            return new SyncResult(Outcome.UP_TO_DATE, List.of());
        }
        Answer answer = converted.attempt("merge", "--quiet", "--no-edit", plan.autoBranch());
        if (answer.succeeded()) {
            return new SyncResult(Outcome.MERGED, List.of());
        }
        List<MergeConflict> conflicts = conflicts(converted);
        if (conflicts.isEmpty()) {
            converted.attempt("merge", "--abort");
            throw new IllegalStateException("git không merge được: " + answer.output());
        }
        return new SyncResult(Outcome.CONFLICTS, conflicts);
    }

    private SyncResult unfinishedMerge(GitRepository converted) throws IOException, InterruptedException {
        List<MergeConflict> conflicts = conflicts(converted);
        if (conflicts.isEmpty()) {
            throw new IllegalStateException(
                    "Lần merge trước đã gỡ hết xung đột nhưng chưa commit. Chạy git commit trong " + folder
                            + " rồi chạy lại.");
        }
        return new SyncResult(Outcome.STILL_IN_CONFLICT, conflicts);
    }

    private List<MergeConflict> conflicts(GitRepository converted) throws IOException, InterruptedException {
        // Each line is "mode id stage<TAB>path"; stage 2 is the target, stage 3 the new code.
        Map<String, Set<String>> stages = new LinkedHashMap<>();
        for (String line : converted.lines("ls-files", "--unmerged")) {
            int tab = line.indexOf('\t');
            stages.computeIfAbsent(line.substring(tab + 1), path -> new TreeSet<>())
                    .add(line.substring(tab - 1, tab));
        }
        List<MergeConflict> result = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : stages.entrySet()) {
            String file = entry.getKey();
            if (!entry.getValue().containsAll(Set.of("2", "3"))) {
                result.add(new MergeConflict(file, 0, "một bên sửa, một bên đã xóa hoặc đổi tên file"));
                continue;
            }
            // Conflict markers are ASCII, so a file in another encoding is still searched correctly.
            String text = new String(Files.readAllBytes(folder.resolve(file)), StandardCharsets.UTF_8);
            List<MergeConflict> marked = MergeConflict.inText(file, text);
            result.addAll(
                    marked.isEmpty()
                            ? List.of(new MergeConflict(file, 0, "không còn dấu xung đột, chỉ cần git add"))
                            : marked);
        }
        return result;
    }

    /** On another machine the branches may exist only as remote branches after a fetch. */
    private void adoptRemoteBranch(String branch) throws IOException, InterruptedException {
        if (localCommit(branch) == null && commit(branch) != null) {
            working.run(
                    "branch",
                    "--quiet",
                    "--track",
                    branch,
                    remoteBranches(branch).get(0));
        }
    }

    /** The commit of a local branch, or else of the only remote branch with this name; null when there is none. */
    private String commit(String branch) throws IOException, InterruptedException {
        String local = localCommit(branch);
        if (local != null) {
            return local;
        }
        List<String> remote = remoteBranches(branch);
        return remote.size() == 1 ? working.run("rev-parse", remote.get(0)) : null;
    }

    private String localCommit(String branch) throws IOException, InterruptedException {
        Answer answer = working.attempt("rev-parse", "--quiet", "--verify", HEADS + branch + "^{commit}");
        return answer.succeeded() ? answer.output() : null;
    }

    private List<String> remoteBranches(String branch) throws IOException, InterruptedException {
        return working.lines("for-each-ref", "--format=%(refname)", "refs/remotes/*/" + branch);
    }

    private boolean isAncestor(String ancestor, String commit) throws IOException, InterruptedException {
        return working.attempt("merge-base", "--is-ancestor", ancestor, commit).succeeded();
    }

    /** The folders of this repository that still exist, each with its branch or an empty text. */
    private Map<Path, String> worktrees() throws IOException, InterruptedException {
        Map<Path, String> result = new LinkedHashMap<>();
        Path current = null;
        for (String line : working.lines("worktree", "list", "--porcelain")) {
            if (line.startsWith("worktree ")) {
                current = Path.of(line.substring("worktree ".length())).normalize();
                result.put(current, "");
            } else if (line.startsWith("branch ")) {
                result.put(current, line.substring("branch ".length()));
            }
        }
        return result;
    }

    private boolean isWorktree() throws IOException, InterruptedException {
        for (Path worktree : worktrees().keySet()) {
            if (isSameFolder(worktree, folder)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isInside(Path folder, Path parent) throws IOException {
        for (Path current = folder; current != null; current = current.getParent()) {
            if (isSameFolder(current, parent)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Compares folders and not their names: git answers with full names, while the user, or TEMP on Windows, may give a
     * short name such as TRUONG~1, a junction or a substituted drive.
     */
    private static boolean isSameFolder(Path first, Path second) throws IOException {
        if (first == null || second == null) {
            return first == second;
        }
        if (Files.exists(first) && Files.exists(second)) {
            return Files.isSameFile(first, second);
        }
        // A folder that does not exist has only its name, below a parent that may exist.
        return !Files.exists(first)
                && !Files.exists(second)
                && Objects.equals(first.getFileName(), second.getFileName())
                && isSameFolder(first.getParent(), second.getParent());
    }

    private boolean isEmptyFolder() throws IOException {
        if (!Files.isDirectory(folder)) {
            return false;
        }
        try (Stream<Path> children = Files.list(folder)) {
            return children.findAny().isEmpty();
        }
    }
}
