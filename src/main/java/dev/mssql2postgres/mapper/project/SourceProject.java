package dev.mssql2postgres.mapper.project;

import dev.mssql2postgres.mapper.config.ConversionConfig.ProjectLine;
import dev.mssql2postgres.mapper.xml.MapperDocument;
import dev.mssql2postgres.mapper.xml.MapperXmlParser;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** The source folder of one module. Build output and hidden folders are ignored. */
public final class SourceProject {

    private static final Set<String> SKIPPED_FOLDERS = Set.of("target", "build", "node_modules");

    private final Path root;
    private final List<Path> files = new ArrayList<>();

    public SourceProject(Path root) throws IOException {
        this.root = root.toRealPath();
        Files.walkFileTree(this.root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) {
                String name = folder.getFileName().toString();
                boolean skip = !folder.equals(SourceProject.this.root)
                        && (name.startsWith(".") || SKIPPED_FOLDERS.contains(name));
                return skip ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                files.add(file);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    public Path root() {
        return root;
    }

    /** XML files that look like mappers, without parsing them. */
    public List<Path> mapperFiles() throws IOException {
        List<Path> result = new ArrayList<>();
        for (Path file : files) {
            boolean mapper = file.toString().endsWith(".xml")
                    && new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1).contains("<mapper");
            if (mapper) {
                result.add(file);
            }
        }
        return result;
    }

    /** Mapper files by path. A mapper that is not valid UTF-8 or not well-formed stops the run. */
    public Map<Path, MapperDocument> mappers() throws IOException {
        Map<Path, MapperDocument> result = new LinkedHashMap<>();
        for (Path file : mapperFiles()) {
            MapperDocument document = MapperXmlParser.parse(nameOf(file), decode(file, Files.readAllBytes(file)));
            if (document.isMapper()) {
                result.put(file, document);
            }
        }
        return result;
    }

    private static String decode(Path file, byte[] bytes) throws IOException {
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new IOException(file + " is not valid UTF-8", e);
        }
    }

    public List<String> javaSources() throws IOException {
        List<String> result = new ArrayList<>();
        for (Path file : files) {
            if (file.toString().endsWith(".java")) {
                result.add(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
            }
        }
        return result;
    }

    public List<ProjectLineFinding> linesToChange(List<ProjectLine> rules) throws IOException {
        List<ProjectLineFinding> result = new ArrayList<>();
        for (Path file : files) {
            String name = file.getFileName().toString();
            String extension = name.substring(name.lastIndexOf('.') + 1);
            List<ProjectLine> applicable = rules.stream()
                    .filter(rule -> List.of(rule.files().split(",")).contains(extension))
                    .toList();
            if (applicable.isEmpty()) {
                continue;
            }
            String[] lines = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).split("\n", -1);
            for (ProjectLine rule : applicable) {
                Pattern pattern = Pattern.compile(rule.regex());
                for (int i = 0; i < lines.length; i++) {
                    if (pattern.matcher(lines[i]).find()) {
                        result.add(new ProjectLineFinding(nameOf(file), i + 1, rule.advice()));
                    }
                }
            }
        }
        return result;
    }

    private String nameOf(Path file) {
        return root.getFileName() + "/" + root.relativize(file).toString().replace('\\', '/');
    }
}
