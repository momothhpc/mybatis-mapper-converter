package dev.mssql2postgres.mapper.menu;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.IntStream;

/** Asks questions on the console until the answer makes sense. */
public final class MenuInput {

    /** The input was closed, for example with Ctrl+Z. */
    static final class ClosedException extends RuntimeException {}

    private final BufferedReader reader;
    private final PrintStream console;

    public MenuInput(InputStream in, PrintStream console) {
        this.reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        this.console = console;
    }

    String line(String question) throws IOException {
        console.print(question);
        console.flush();
        String answer = reader.readLine();
        if (answer == null) {
            throw new ClosedException();
        }
        return answer.strip();
    }

    int choice(int highest) throws IOException {
        return choice(0, highest);
    }

    int choice(int lowest, int highest) throws IOException {
        while (true) {
            String answer = line("Chọn số: ");
            int number = answer.matches("\\d{1,4}") ? Integer.parseInt(answer) : -1;
            if (number >= lowest && number <= highest) {
                return number;
            }
            console.println("Nhập một số từ " + lowest + " đến " + highest + ".");
        }
    }

    boolean yes(String question) throws IOException {
        while (true) {
            String answer = line(question + " (c = có, k = không): ").toLowerCase();
            if (List.of("c", "có", "co", "y", "yes").contains(answer)) {
                return true;
            }
            if (List.of("k", "không", "khong", "n", "no").contains(answer)) {
                return false;
            }
        }
    }

    /** An existing folder, or null when the user just presses Enter. */
    Path folder(String question) throws IOException {
        return existing(question, Files::isDirectory, "Không có thư mục này.");
    }

    /** An existing file, or null when the user just presses Enter. */
    Path file(String question) throws IOException {
        return existing(question, Files::isRegularFile, "Không có file này.");
    }

    private Path existing(String question, Predicate<Path> valid, String problem) throws IOException {
        while (true) {
            String answer = line(question);
            if (answer.isEmpty()) {
                return null;
            }
            Path path = path(answer);
            if (path != null && valid.test(path)) {
                return path;
            }
            console.println(problem);
        }
    }

    /** The absolute path, or null when the text is not a path. Quotes from "Copy as path" are dropped. */
    static Path path(String text) {
        try {
            return Path.of(text.replace("\"", "").strip()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }

    /** Numbers such as "1,3" as positions from 0; "*" gives all, an empty answer the current choice. */
    List<Integer> several(String question, int count, List<Integer> current) throws IOException {
        while (true) {
            String answer = line(question);
            if (answer.isEmpty() && !current.isEmpty()) {
                return current;
            }
            if (answer.equals("*")) {
                return IntStream.range(0, count).boxed().toList();
            }
            List<Integer> chosen = new ArrayList<>();
            for (String part : answer.split("[,\\s]+")) {
                if (part.matches("\\d{1,4}") && Integer.parseInt(part) >= 1 && Integer.parseInt(part) <= count) {
                    chosen.add(Integer.parseInt(part) - 1);
                } else {
                    chosen.clear();
                    break;
                }
            }
            if (!chosen.isEmpty()) {
                return chosen.stream().distinct().sorted().toList();
            }
            console.println("Nhập các số từ 1 đến " + count + ", cách nhau bằng dấu phẩy, hoặc * để chọn tất cả.");
        }
    }
}
