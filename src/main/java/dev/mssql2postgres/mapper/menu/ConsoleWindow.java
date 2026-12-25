package dev.mssql2postgres.mapper.menu;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Windows details: a double-clicked jar has no console, and the console does not start in UTF-8. */
public final class ConsoleWindow {

    /** Must contain a space: "start" takes only a quoted first argument as the title. */
    private static final String TITLE = "Chuyen mapper MyBatis";

    private static final String UTF8_CODE_PAGE = "65001";
    private static final int CODE_PAGE_TIMEOUT_SECONDS = 5;

    private ConsoleWindow() {}

    /** Windows opens a double-clicked jar with javaw.exe, which has no window. */
    public static boolean isMissing() {
        return isWindows()
                && ProcessHandle.current()
                        .info()
                        .command()
                        .map(command -> command.toLowerCase(Locale.ROOT).endsWith("javaw.exe"))
                        .orElse(false);
    }

    /** Starts this jar again in a new console window. */
    public static void openWithMenu() throws IOException {
        String java =
                Path.of(System.getProperty("java.home"), "bin", "java.exe").toString();
        // Started with "-jar", so the class path is the jar itself.
        String jar =
                Path.of(System.getProperty("java.class.path")).toAbsolutePath().toString();
        new ProcessBuilder("cmd.exe", "/c", "start", TITLE, java, "-jar", jar).start();
    }

    /** Standard output in UTF-8, with the Windows console switched to it. */
    public static PrintStream utf8Output() {
        if (isWindows()) {
            useUtf8CodePage();
        }
        return new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
    }

    /** What the user types, or the text that is piped in. */
    public static Reader input() {
        Reader keyboard = isWindows() ? WindowsKeyboard.openOrNull() : null;
        return keyboard == null ? new InputStreamReader(System.in, StandardCharsets.UTF_8) : keyboard;
    }

    /**
     * The code page belongs to the console window, so a child process can change it for this one. The child must inherit
     * standard output, or Java starts it in a hidden console of its own and only that one changes. It must not inherit
     * standard input: it would swallow answers that are piped in.
     */
    private static void useUtf8CodePage() {
        try {
            new ProcessBuilder("cmd.exe", "/c", "chcp " + UTF8_CODE_PAGE + ">nul")
                    .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                    .start()
                    .waitFor(CODE_PAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (IOException e) {
            // Accents may look wrong, but the tool still works.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name").startsWith("Windows");
    }
}
