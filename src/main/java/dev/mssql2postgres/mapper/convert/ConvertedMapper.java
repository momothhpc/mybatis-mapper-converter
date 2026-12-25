package dev.mssql2postgres.mapper.convert;

import dev.mssql2postgres.mapper.xml.MapperDocument;
import java.util.List;

public record ConvertedMapper(MapperDocument original, String convertedText, List<Finding> findings) {

    public boolean changed() {
        return !convertedText.equals(original.text());
    }
}
