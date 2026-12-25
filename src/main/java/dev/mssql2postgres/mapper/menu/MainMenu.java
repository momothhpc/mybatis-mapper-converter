package dev.mssql2postgres.mapper.menu;

import dev.mssql2postgres.mapper.database.DatabaseConversion;
import dev.mssql2postgres.mapper.database.DatabaseType;
import dev.mssql2postgres.mapper.project.GitGuard;
import dev.mssql2postgres.mapper.project.GitRepository;
import dev.mssql2postgres.mapper.project.ProjectModule;
import dev.mssql2postgres.mapper.run.ConversionRun;
import dev.mssql2postgres.mapper.run.RunOptions;
import dev.mssql2postgres.mapper.run.RunResult;
import dev.mssql2postgres.mapper.sync.BranchSync;
import dev.mssql2postgres.mapper.sync.SyncPlan;
import dev.mssql2postgres.mapper.sync.SyncResult;
import java.awt.Desktop;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.IntStream;

/** The numbered menu that opens when the jar is started without a command. */
public final class MainMenu {

    private static final String LINE = "-".repeat(64);

    private final MenuInput input;
    private final PrintStream console;
    private final SettingsStore store;
    private Settings settings;
    private Path lastReport;

    public MainMenu(MenuInput input, PrintStream console, SettingsStore store) throws IOException {
        this.input = input;
        this.console = console;
        this.store = store;
        this.settings = store.load();
    }

    public void run() {
        try {
            while (true) {
                showMain();
                int choice = input.choice(7);
                if (choice == 0) {
                    return;
                }
                attempt(choice);
            }
        } catch (MenuInput.ClosedException e) {
            console.println();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void showMain() {
        console.println();
        console.println(LINE);
        console.println("  CHUYỂN MAPPER MYBATIS");
        console.println(LINE);
        console.println("  Database: " + databases());
        console.println("  Folder  : " + orUnset(settings.project()));
        console.println("  Module  : " + orUnset(String.join(", ", settings.modules())));
        console.println("  Schema  : " + orUnset(String.join(", ", settings.schemas())));
        console.println();
        console.println("  1. Quét thử, chỉ xem báo cáo");
        console.println("  2. Sửa mapper ngay trong folder làm việc");
        console.println("  3. Mở báo cáo gần nhất");
        console.println("  4. Chọn database nguồn và đích");
        console.println("  5. Chọn folder làm việc");
        console.println("  6. Cấu hình");
        console.println("  7. Đồng bộ code mới từ nhánh của database nguồn");
        console.println("  0. Thoát");
        console.println();
    }

    private static String orUnset(String value) {
        return value == null || value.isEmpty() ? "(chưa chọn)" : value;
    }

    /** A failed step is shown and the menu goes on. */
    private void attempt(int choice) {
        try {
            switch (choice) {
                case 1 -> scan();
                case 2 -> convert();
                case 3 -> openLastReport();
                case 4 -> chooseDatabases();
                case 5 -> chooseProject();
                case 6 -> configure();
                default -> syncBranches();
            }
        } catch (MenuInput.ClosedException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            console.println();
            console.println("Không chạy được: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }

    private void scan() throws Exception {
        if (isReady()) {
            finish(new ConversionRun(options(Path.of(settings.project())), console).scan());
        }
    }

    private void convert() throws Exception {
        if (!isReady()) {
            return;
        }
        Path project = Path.of(settings.project());
        String branch = new GitRepository(project).currentBranch();
        if (branch.isEmpty()) {
            console.println("Folder làm việc không nằm trên một nhánh git nên không quay lại được. Tool không sửa.");
            return;
        }
        console.println("Nhánh hiện tại: " + branch);
        console.println("Mapper sửa xong chỉ chạy được trên " + settings.to().label() + ", nên để ở nhánh riêng.");
        String newBranch = input.line("Tên nhánh mới (Enter = sửa ngay trên " + branch + "): ");
        if (!newBranch.isEmpty()) {
            GitGuard.createBranch(project, newBranch);
            console.println("Đã chuyển sang nhánh " + newBranch + ".");
        }
        RunResult result = new ConversionRun(options(project), console).convert(false, this::approve);
        console.println(
                result.written()
                        ? "Đã ghi vào source. Xem lại bằng git diff rồi commit trước khi sửa tay."
                        : "Chưa ghi file nào.");
        finish(result);
    }

    private void syncBranches() throws Exception {
        if (!isReady()) {
            return;
        }
        Path project = Path.of(settings.project());
        SyncMenu menu = new SyncMenu(input, console, project);
        SyncPlan plan = menu.choose(settings.sync(), settings.from(), settings.to());
        BranchSync sync = new BranchSync(project, plan);
        sync.check();
        save(settings.withSync(plan));
        if (!menu.confirm(plan, sync.commitsLeftOut())) {
            console.println("Chưa làm gì.");
            return;
        }
        SyncResult result = sync.run(folder -> new ConversionRun(options(folder), console).rewrite());
        menu.show(plan, result);
        if (result.conflicts().isEmpty()) {
            finish(new ConversionRun(options(sync.convertedProject()), console).scan());
        }
    }

    private boolean approve(int fileCount) {
        try {
            console.println();
            return input.yes("Ghi " + fileCount + " file mapper vào source?");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void finish(RunResult result) throws IOException {
        lastReport = result.reportPage();
        if (input.yes("Mở báo cáo?")) {
            open(lastReport);
        }
    }

    /** Asks for what is still missing; false when there is nothing to run. */
    private boolean isReady() throws IOException {
        if (settings.from() == null || settings.to() == null) {
            chooseDatabases();
        }
        if (!DatabaseConversion.exists(settings.from(), settings.to())) {
            console.println("Chưa có bộ quy tắc cho " + databases() + " nên chưa chạy được. Chọn lại ở mục 4.");
            return false;
        }
        if (settings.project() == null || settings.modules().isEmpty()) {
            chooseProject();
        }
        return !settings.modules().isEmpty();
    }

    private RunOptions options(Path project) {
        return new RunOptions(
                settings.from(),
                settings.to(),
                settings.modules().stream()
                        .map(name -> project.resolve(name).normalize())
                        .toList(),
                Path.of(settings.out()),
                settings.config() == null ? null : Path.of(settings.config()),
                settings.schemas().stream().map(Path::of).toList(),
                settings.skipCheck());
    }

    private void openLastReport() throws IOException {
        Path report = lastReport == null ? newestReport() : lastReport;
        if (report == null) {
            console.println("Chưa có báo cáo nào trong " + settings.out());
        } else {
            open(report);
        }
    }

    private Path newestReport() throws IOException {
        Path out = Path.of(settings.out());
        if (!Files.isDirectory(out)) {
            return null;
        }
        try (var folders = Files.list(out)) {
            return folders.map(folder -> folder.resolve("report.html"))
                    .filter(Files::isRegularFile)
                    .max(Path::compareTo)
                    .orElse(null);
        }
    }

    private void open(Path report) throws IOException {
        console.println(report);
        if (!GraphicsEnvironment.isHeadless() && Desktop.isDesktopSupported()) {
            Desktop.getDesktop().open(report.toFile());
        }
    }

    private String databases() {
        return settings.from() == null || settings.to() == null
                ? orUnset(null)
                : settings.from().label() + " -> " + settings.to().label();
    }

    private void chooseDatabases() throws IOException {
        List<DatabaseType> all = List.of(DatabaseType.values());
        console.println();
        console.println("  Database nguồn (mapper đang viết cho):");
        DatabaseType from =
                chooseDatabase(all, type -> all.stream().anyMatch(target -> DatabaseConversion.exists(type, target)));
        console.println();
        console.println("  Database đích (cần chuyển sang):");
        List<DatabaseType> targets = all.stream().filter(type -> type != from).toList();
        DatabaseType to = chooseDatabase(targets, type -> DatabaseConversion.exists(from, type));
        save(settings.withDatabases(from, to));
        console.println("Đã chọn " + databases() + ".");
    }

    private DatabaseType chooseDatabase(List<DatabaseType> types, Predicate<DatabaseType> hasRules) throws IOException {
        for (int i = 0; i < types.size(); i++) {
            DatabaseType type = types.get(i);
            console.println(
                    "  " + (i + 1) + ". " + type.label() + (hasRules.test(type) ? "" : " (chưa có bộ quy tắc)"));
        }
        return types.get(input.choice(1, types.size()) - 1);
    }

    private void chooseProject() throws IOException {
        String keep = settings.project() == null ? "" : " (Enter = giữ " + settings.project() + ")";
        Path folder = input.folder("Đường dẫn folder làm việc" + keep + ": ");
        if (folder == null) {
            if (settings.project() == null) {
                return;
            }
            folder = Path.of(settings.project());
        }
        List<ProjectModule> modules = ProjectModule.of(folder);
        console.println();
        for (int i = 0; i < modules.size(); i++) {
            console.printf("  %d. %-28s %s%n", i + 1, modules.get(i).name(), describe(modules.get(i)));
        }
        List<Integer> current = folder.toString().equals(settings.project())
                ? IntStream.range(0, modules.size())
                        .filter(i -> settings.modules().contains(modules.get(i).name()))
                        .boxed()
                        .toList()
                : List.of();
        String keepModules = current.isEmpty() ? "" : ", Enter = giữ lựa chọn cũ";
        List<Integer> chosen =
                input.several("Chọn module (ví dụ 1,3; * = tất cả" + keepModules + "): ", modules.size(), current);
        save(settings.withProject(
                folder.toString(),
                chosen.stream().map(i -> modules.get(i).name()).toList()));
    }

    private static String describe(ProjectModule module) {
        if (module.mappers() == 0) {
            return "không có mapper, chỉ dò code Java và cấu hình";
        }
        String size = module.mappers() + " mapper, " + module.statements() + " câu";
        return module.procedureCalls() == 0
                ? size
                : size + ", trong đó " + module.procedureCalls() + " câu gọi stored procedure";
    }

    private void configure() throws IOException {
        while (true) {
            console.println();
            console.println("  1. File V1__tables.sql    : " + orUnset(String.join(", ", settings.schemas())));
            console.println("  2. Thư mục báo cáo        : " + settings.out());
            console.println("  3. File quy tắc riêng     : "
                    + (settings.config() == null ? "(dùng bản có sẵn)" : settings.config()));
            console.println("  4. Kiểm bằng PostgreSQL   : " + (settings.skipCheck() ? "tắt" : "bật"));
            console.println("  0. Quay lại");
            console.println();
            switch (input.choice(4)) {
                case 1 -> chooseSchemas();
                case 2 -> chooseOut();
                case 3 -> chooseConfig();
                case 4 -> save(settings.withSkipCheck(!settings.skipCheck()));
                default -> {
                    return;
                }
            }
        }
    }

    private void chooseSchemas() throws IOException {
        console.println("Nhập từng file, Enter để kết thúc. Không nhập file nào thì bỏ cấu hình này.");
        List<String> files = new ArrayList<>();
        Path file = input.file("File 1: ");
        while (file != null) {
            files.add(file.toString());
            file = input.file("File " + (files.size() + 1) + ": ");
        }
        save(settings.withSchemas(files));
    }

    private void chooseOut() throws IOException {
        String answer = input.line("Thư mục báo cáo (Enter = giữ nguyên): ");
        if (answer.isEmpty()) {
            return;
        }
        Path folder = MenuInput.path(answer);
        if (folder == null || Files.isRegularFile(folder)) {
            console.println("Không dùng được đường dẫn này.");
            return;
        }
        save(settings.withOut(folder.toString()));
        lastReport = null;
    }

    private void chooseConfig() throws IOException {
        Path file = input.file("File quy tắc .yml (Enter = dùng bản có sẵn): ");
        save(settings.withConfig(file == null ? null : file.toString()));
    }

    private void save(Settings changed) throws IOException {
        settings = changed;
        store.save(changed);
    }
}
