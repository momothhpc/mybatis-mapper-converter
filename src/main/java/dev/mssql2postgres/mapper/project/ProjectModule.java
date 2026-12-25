package dev.mssql2postgres.mapper.project;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * A folder of a Java project that is converted on its own.
 *
 * @param name folder name inside the project; "." for the project folder itself
 * @param procedureCalls statements that call a stored procedure
 */
public record ProjectModule(String name, int mappers, int statements, int procedureCalls) {

    private static final List<String> BUILD_FILES = List.of("pom.xml", "build.gradle", "build.gradle.kts");
    private static final Pattern STATEMENT = Pattern.compile("<(select|insert|update|delete)\\b");
    private static final Pattern PROCEDURE_CALL = Pattern.compile("statementType\\s*=\\s*[\"']CALLABLE[\"']");

    /** The folders with a build file right below the project, or the project itself when it has none. */
    public static List<ProjectModule> of(Path project) throws IOException {
        List<Path> folders;
        try (Stream<Path> children = Files.list(project)) {
            folders = children.filter(ProjectModule::hasBuildFile).sorted().toList();
        }
        List<ProjectModule> result = new ArrayList<>();
        for (Path folder : folders) {
            result.add(read(folder.getFileName().toString(), folder));
        }
        return result.isEmpty() ? List.of(read(".", project)) : result;
    }

    private static boolean hasBuildFile(Path folder) {
        return BUILD_FILES.stream().anyMatch(name -> Files.isRegularFile(folder.resolve(name)));
    }

    private static ProjectModule read(String name, Path folder) throws IOException {
        List<Path> files = new SourceProject(folder).mapperFiles();
        int statements = 0;
        int procedureCalls = 0;
        for (Path file : files) {
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            statements += (int) STATEMENT.matcher(text).results().count();
            procedureCalls += (int) PROCEDURE_CALL.matcher(text).results().count();
        }
        return new ProjectModule(name, files.size(), statements, procedureCalls);
    }
}
