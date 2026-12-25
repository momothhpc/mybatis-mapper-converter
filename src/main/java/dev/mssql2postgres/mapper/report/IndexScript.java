package dev.mssql2postgres.mapper.report;

import dev.mssql2postgres.mapper.performance.SearchedColumn;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

/** suggested-indexes.sql: trigram indexes for LIKE '%...%', all commented out because each one slows down writes. */
public final class IndexScript {

    public static final String FILE_NAME = "suggested-indexes.sql";

    private static final int MAX_IDENTIFIER_LENGTH = 63;
    private static final String SUFFIX = "_trgm";
    private static final String HEADER = """
            -- Index gợi ý cho các cột được tìm bằng LIKE '%từ%'.
            -- Mỗi index làm INSERT/UPDATE chậm hơn và tốn dung lượng, nên tất cả đang để trong chú thích.
            -- Chỉ bỏ chú thích cho bảng lớn và cột người dùng thật sự tìm. Từ tìm phải có ít nhất 3 ký tự.
            -- Chạy EXPLAIN (ANALYZE) trước và sau để chắc PostgreSQL có dùng index, nhất là cột có COLLATE ci.
            -- CREATE INDEX CONCURRENTLY không chạy được trong transaction.

            -- CREATE EXTENSION IF NOT EXISTS pg_trgm;

            """;

    private IndexScript() {}

    public static void write(List<SearchedColumn> columns, Path file) throws IOException {
        String statements = columns.stream().map(IndexScript::statement).collect(Collectors.joining("\n"));
        Files.writeString(file, HEADER + statements, StandardCharsets.UTF_8);
    }

    private static String statement(SearchedColumn searched) {
        String name = "ix_" + searched.table() + "_" + searched.column();
        String shortName = name.substring(0, Math.min(name.length(), MAX_IDENTIFIER_LENGTH - SUFFIX.length()));
        return "-- %d câu: %s%n-- CREATE INDEX CONCURRENTLY IF NOT EXISTS %s ON %s USING gin (%s gin_trgm_ops);%n"
                .formatted(
                        searched.statements().size(),
                        String.join(", ", searched.statements()),
                        shortName + SUFFIX,
                        searched.table(),
                        searched.column());
    }
}
