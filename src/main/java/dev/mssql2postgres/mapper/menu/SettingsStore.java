package dev.mssql2postgres.mapper.menu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import tools.jackson.core.JacksonException;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Keeps the settings of the menu in the user's home folder, so that a new build of the jar still finds them. */
public final class SettingsStore {

    private static final String FOLDER = "mapper-mssql-2-postgres";

    private final Path folder;
    private final YAMLMapper mapper = new YAMLMapper();

    public SettingsStore(Path folder) {
        this.folder = folder;
    }

    public static SettingsStore inUserHome() {
        return new SettingsStore(Path.of(System.getProperty("user.home"), FOLDER));
    }

    Path file() {
        return folder.resolve("settings.yml");
    }

    public Settings load() throws IOException {
        Settings defaults = Settings.defaults(folder.resolve("reports"));
        if (!Files.exists(file())) {
            return defaults;
        }
        try {
            Settings saved = mapper.readValue(Files.readString(file()), Settings.class);
            return saved.out() == null ? saved.withOut(defaults.out()) : saved;
        } catch (JacksonException e) {
            throw new IOException("Không đọc được " + file() + ". Sửa hoặc xóa file này rồi mở lại.", e);
        }
    }

    public void save(Settings settings) throws IOException {
        Files.createDirectories(folder);
        Files.writeString(file(), mapper.writeValueAsString(settings));
    }
}
