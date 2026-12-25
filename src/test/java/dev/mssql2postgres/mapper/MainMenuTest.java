package dev.mssql2postgres.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import dev.mssql2postgres.mapper.menu.MainMenu;
import dev.mssql2postgres.mapper.menu.MenuInput;
import dev.mssql2postgres.mapper.menu.SettingsStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MainMenuTest {

    private static final String MAPPER =
            "<mapper namespace=\"T\"><select id=\"q\">select isnull(a, 0) from t</select></mapper>";

    @TempDir
    private Path folder;

    private Path project;
    private Path mapper;

    @BeforeEach
    void createProject() throws Exception {
        project = Files.createDirectories(folder.resolve("Dự án shop"));
        mapper = module("orders", MAPPER);
        module(
                "legacy",
                "<mapper namespace=\"L\"><select id=\"p\" statementType=\"CALLABLE\">{call p}</select></mapper>");
        git("init", "--quiet", "--initial-branch=main");
        git("add", ".");
        git("-c", "user.name=t", "-c", "user.email=t@example.com", "commit", "--quiet", "-m", "start");
    }

    private Path module(String name, String content) throws IOException {
        Path module = Files.createDirectories(project.resolve(name));
        Files.writeString(module.resolve("pom.xml"), "<project/>");
        return Files.writeString(
                Files.createDirectories(module.resolve("Đơn hàng")).resolve("AMapper.xml"), content);
    }

    private void git(String... arguments) throws Exception {
        String[] command = new String[arguments.length + 3];
        command[0] = "git";
        command[1] = "-C";
        command[2] = project.toString();
        System.arraycopy(arguments, 0, command, 3, arguments.length);
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as(output).isZero();
    }

    private String run(String... answers) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PrintStream console = new PrintStream(output, true, StandardCharsets.UTF_8);
        MenuInput menuInput = new MenuInput(new StringReader(String.join("\n", answers) + "\n"), console);
        new MainMenu(menuInput, console, new SettingsStore(folder.resolve("home"))).run();
        return output.toString(StandardCharsets.UTF_8);
    }

    /** Chooses the project and turns the PostgreSQL check off, which these tests do not need. */
    private void configure() throws IOException {
        run("4", "1", "1", "5", "\"" + project + "\"", "2", "6", "4", "0", "0");
    }

    @Test
    void listsModulesWithoutChoosingForTheUser() throws IOException {
        String output = run("5", "\"" + project + "\"", "", "2", "0");
        assertThat(output)
                .contains("1 mapper, 1 câu, trong đó 1 câu gọi stored procedure")
                .contains("Nhập các số từ 1 đến 2");
        assertThat(run("0")).contains("Module  : orders").contains(project.toString());
        assertThat(run("5", "", "", "0")).contains("Enter = giữ lựa chọn cũ").contains("Module  : orders");
        assertThat(run("5", "", "*", "0")).contains("Module  : legacy, orders");
    }

    @Test
    void remembersTheDatabasesAndRefusesPairsWithoutRules() throws IOException {
        configure();
        assertThat(run("0")).contains("Database: SQL Server -> PostgreSQL");
        assertThat(run("4", "3", "0", "2", "0"))
                .contains("3. MySQL (chưa có bộ quy tắc)")
                .contains("Nhập một số từ 1 đến 4.")
                .contains("Đã chọn MySQL -> PostgreSQL.");
        assertThat(run("2", "0"))
                .contains("Chưa có bộ quy tắc cho MySQL -> PostgreSQL")
                .doesNotContain("Nhánh");
        assertThat(mapper).hasContent(MAPPER);
    }

    @Test
    void asksForTheDatabasesBeforeTheFirstRun() throws IOException {
        run("5", "\"" + project + "\"", "2", "6", "4", "0", "0");
        assertThat(run("1", "1", "1", "k", "0")).contains("Database nguồn").contains("cần sửa: 1");
    }

    @Test
    void scanLeavesTheSourceAlone() throws IOException {
        configure();
        assertThat(run("1", "k", "0")).contains("cần sửa: 1").contains("report.html");
        assertThat(mapper).hasContent(MAPPER);
    }

    @Test
    void convertsOnANewBranchAfterConfirmation() throws IOException {
        configure();
        assertThat(run("2", "", "k", "k", "0")).contains("Chưa ghi file nào.");
        assertThat(mapper).hasContent(MAPPER);
        assertThat(run("2", "postgres", "c", "k", "0")).contains("Đã ghi vào source.");
        assertThat(Files.readString(mapper)).contains("COALESCE(a, 0)");
        assertThat(Files.readString(project.resolve(".git/HEAD"))).contains("refs/heads/postgres");
    }

    @Test
    void syncsABranchWithoutTouchingTheWorkingFolder() throws Exception {
        configure();
        git("config", "user.name", "t");
        git("config", "user.email", "t@example.com");
        assertThat(run("7", "", "", "", "k", "0")).contains("1. main").contains("Chưa làm gì.");
        assertThat(run("7", "1", "", "", "c", "k", "0"))
                .contains("Đã tạo nhánh postgresql")
                .contains("cần sửa: 0");
        assertThat(mapper).hasContent(MAPPER);
        assertThat(Files.readString(project.resolve(".git/HEAD"))).contains("refs/heads/main");
        Path converted = folder.resolve("Dự án shop-postgresql/orders/Đơn hàng/AMapper.xml");
        assertThat(Files.readString(converted)).contains("COALESCE(a, 0)");

        Files.writeString(converted, "x");
        assertThat(run("7", "", "", "", "c", "0")).contains("còn thay đổi chưa commit");
        assertThat(converted).hasContent("x");
    }

    @Test
    void refusesUncommittedMappersAndGoesOn() throws IOException {
        configure();
        Files.writeString(mapper, MAPPER + "\n");
        assertThat(run("2", "", "9", "0"))
                .contains("chưa commit")
                .contains("orders/Đơn hàng/AMapper.xml")
                .contains("Nhập một số từ 0 đến 7.");
        assertThat(mapper).hasContent(MAPPER);
    }
}
