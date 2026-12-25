package dev.mssql2postgres.mapper.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.dataformat.yaml.YAMLMapper;

public final class ConversionConfigLoader {

    private static final String BUNDLED = "/conversion.yml";

    private ConversionConfigLoader() {}

    /** @param file overrides the bundled rules; null uses them */
    public static ConversionConfig load(Path file) throws IOException {
        YAMLMapper mapper = YAMLMapper.builder()
                .propertyNamingStrategy(PropertyNamingStrategies.KEBAB_CASE)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        try (InputStream in =
                file == null ? ConversionConfigLoader.class.getResourceAsStream(BUNDLED) : Files.newInputStream(file)) {
            return mapper.readValue(in, ConversionConfig.class);
        }
    }
}
