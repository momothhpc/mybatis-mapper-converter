package dev.mssql2postgres.mapper.menu;

import dev.mssql2postgres.mapper.database.DatabaseType;
import dev.mssql2postgres.mapper.project.GitRepository;
import dev.mssql2postgres.mapper.sync.MergeConflict;
import dev.mssql2postgres.mapper.sync.SyncPlan;
import dev.mssql2postgres.mapper.sync.SyncResult;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/** The questions and answers of the menu entry that keeps two branches in step. */
final class SyncMenu {

    private static final int LISTED_BRANCHES = 9;

    private final MenuInput input;
    private final PrintStream console;
    private final GitRepository repository;

    SyncMenu(MenuInput input, PrintStream console, Path project) {
        this.input = input;
        this.console = console;
        this.repository = new GitRepository(project);
    }

    /** @param last the plan of the previous run, or null */
    SyncPlan choose(SyncPlan last, DatabaseType from, DatabaseType to) throws IOException, InterruptedException {
        if (!repository.attempt("rev-parse", "--verify", "HEAD").succeeded()) {
            throw new IllegalStateException("Folder làm việc chưa nằm trong git hoặc chưa có commit nào.");
        }
        String source = chooseSource(last, from);
        String target =
                answerOr("Tên nhánh " + to.label(), last == null ? to.name().toLowerCase(Locale.ROOT) : last.target());
        String folder = last != null && last.target().equals(target) ? last.folder() : defaultFolder(target);
        while (true) {
            Path chosen = MenuInput.path(answerOr("Folder riêng cho nhánh " + target, folder));
            if (chosen != null) {
                return new SyncPlan(source, target, chosen.toString());
            }
            console.println("Không dùng được đường dẫn này.");
        }
    }

    private String chooseSource(SyncPlan last, DatabaseType from) throws IOException, InterruptedException {
        List<String> branches =
                repository
                        .lines("for-each-ref", "--sort=-committerdate", "--format=%(refname:short)", "refs/heads")
                        .stream()
                        .filter(name -> last == null
                                || !List.of(last.target(), last.autoBranch()).contains(name))
                        .limit(LISTED_BRANCHES)
                        .toList();
        console.println();
        console.println("  Nhánh " + from.label() + " mới commit gần đây:");
        for (int i = 0; i < branches.size(); i++) {
            console.println("  " + (i + 1) + ". " + branches.get(i));
        }
        String current = repository.currentBranch();
        String usual = last != null ? last.source() : current.isEmpty() ? branches.get(0) : current;
        String answer = answerOr("Lấy code từ nhánh nào, nhập số hoặc tên", usual);
        boolean listed =
                answer.matches("\\d") && Integer.parseInt(answer) >= 1 && Integer.parseInt(answer) <= branches.size();
        return listed ? branches.get(Integer.parseInt(answer) - 1) : answer;
    }

    private String answerOr(String question, String usual) throws IOException {
        String answer = input.line(question + " (Enter = " + usual + "): ");
        return answer.isEmpty() ? usual : answer;
    }

    private String defaultFolder(String target) throws IOException, InterruptedException {
        Path root = Path.of(repository.run("rev-parse", "--show-toplevel"));
        return root.resolveSibling(root.getFileName() + "-" + target.replace('/', '-'))
                .toString();
    }

    /** @param commitsLeftOut commits of the last run that the source branch does not have */
    boolean confirm(SyncPlan plan, int commitsLeftOut) throws IOException, InterruptedException {
        console.println();
        console.println("  1. Lấy code đã commit của " + plan.source() + ", convert lại từ đầu");
        console.println("  2. Ghi vào nhánh " + plan.autoBranch() + " (chỉ tool ghi, đừng sửa tay ở đây)");
        console.println("  3. Merge vào nhánh " + plan.target() + " trong " + plan.folder());
        console.println("  Folder làm việc giữ nguyên. Tool không push.");
        int uncommitted = repository
                .lines("status", "--porcelain", "--untracked-files=no")
                .size();
        if (uncommitted > 0 && repository.currentBranch().equals(plan.source())) {
            console.println(
                    "  Lưu ý: folder làm việc còn " + uncommitted + " file chưa commit, phần đó không được lấy.");
        }
        if (commitsLeftOut > 0) {
            console.println("  CẨN THẬN: nhánh " + plan.source() + " thiếu " + commitsLeftOut
                    + " commit đã đồng bộ lần trước. Làm tiếp thì các thay đổi đó bị bỏ khỏi " + plan.target() + ".");
        }
        console.println();
        return input.yes("Làm tiếp?");
    }

    void show(SyncPlan plan, SyncResult result) {
        console.println();
        switch (result.outcome()) {
            case CREATED ->
                console.println("Đã tạo nhánh " + plan.target() + " trong " + plan.folder()
                        + ". Từ giờ sửa tay cho database mới ở đó.");
            case MERGED -> console.println("Đã merge code mới vào " + plan.target() + ", không có xung đột.");
            case UP_TO_DATE -> console.println("Không có code mới, " + plan.target() + " đã đủ.");
            case CONFLICTS -> showConflicts(plan, "Merge dừng lại vì có chỗ vừa sửa tay vừa đổi ở code mới:", result);
            case STILL_IN_CONFLICT -> showConflicts(plan, "Lần merge trước còn xung đột, chưa làm gì thêm:", result);
        }
    }

    private void showConflicts(SyncPlan plan, String title, SyncResult result) {
        console.println(title);
        String file = "";
        for (MergeConflict conflict : result.conflicts()) {
            if (!conflict.file().equals(file)) {
                file = conflict.file();
                console.println("  " + file);
            }
            console.println(
                    "    - " + (conflict.line() == 0 ? "" : "dòng " + conflict.line() + ": ") + conflict.description());
        }
        console.println();
        console.println("Mở " + plan.folder() + " để gỡ. Trong mỗi chỗ, phần trên dấu ======= là bản đang có của "
                + plan.target() + ", phần dưới là code mới đã convert.");
        console.println("Gỡ xong thì git add, git commit trong folder đó, rồi chạy lại mục 7 để kiểm.");
        console.println("Muốn bỏ lần merge này: git merge --abort trong folder đó.");
    }
}
