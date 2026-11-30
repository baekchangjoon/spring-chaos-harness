package com.chaos.report;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * 병합 셀 저장소(docs/reports/gap-cells.json). 같은 키는 새 셀이 이긴다.
 * 저장은 같은 디렉터리의 임시 파일 → ATOMIC_MOVE 로 한다(중단 시 반쯤 쓰인 파일 방지).
 */
public final class CellStore {

    /** 직렬화 seam — 테스트에서 실패를 주입한다. */
    @FunctionalInterface
    public interface Serializer {
        void write(OutputStream out, List<Cell> cells) throws IOException;
    }

    public static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .build();

    public static final Serializer JSON_SERIALIZER = (out, cells) -> {
        MAPPER.writeValue(new NonClosing(out), cells);
        out.write('\n');
    };

    private final Map<String, Cell> byKey = new TreeMap<>();

    public static CellStore load(Path file) {
        CellStore s = new CellStore();
        if (Files.exists(file)) {
            s.merge(readCells(file));
        }
        return s;
    }

    public static List<Cell> readCells(Path file) {
        try {
            return MAPPER.readValue(file.toFile(), new TypeReference<List<Cell>>() { });
        } catch (IOException e) {
            throw new UncheckedIOException("셀 파일을 읽지 못했다: " + file, e);
        }
    }

    public void merge(Collection<Cell> cells) {
        cells.forEach(c -> byKey.put(c.key(), c));
    }

    public List<Cell> cells() {
        return List.copyOf(byKey.values());
    }

    public void save(Path file) throws IOException {
        save(file, JSON_SERIALIZER);
    }

    void save(Path file, Serializer serializer) throws IOException {
        save(file, serializer, p -> { });
    }

    void save(Path file, Serializer serializer, Consumer<Path> tempObserver) throws IOException {
        Path dir = file.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, "." + file.getFileName(), ".tmp");
        try {
            // createTempFile 은 0600 — 커밋 파일의 모드가 바뀌지 않게 rw-r--r-- 로 둔다
            Files.setPosixFilePermissions(tmp, java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"));
        } catch (UnsupportedOperationException ignored) {
            // POSIX 가 아닌 파일시스템
        }
        tempObserver.accept(tmp);
        try {
            try (OutputStream out = Files.newOutputStream(tmp)) {
                List<Cell> sorted = new ArrayList<>(byKey.values());
                sorted.sort(Comparator.comparing(Cell::key));
                serializer.write(out, sorted);
            }
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
    }

    /** Jackson 이 스트림을 닫지 않게 한다(뒤에 개행을 쓰기 위해). */
    private static final class NonClosing extends java.io.FilterOutputStream {
        NonClosing(OutputStream out) {
            super(out);
        }

        @Override
        public void close() throws IOException {
            flush();
        }
    }
}
