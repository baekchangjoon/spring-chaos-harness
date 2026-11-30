package com.chaos.report;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** build/chaos/&lt;runId&gt;/meta.json 입출력. 실행 디렉터리 이름은 yyyyMMdd-HHmmss-xxxx. */
public final class RunMetaIo {

    public static final Pattern RUN_DIR = Pattern.compile("^\\d{8}-\\d{6}-[0-9a-f]{4}$");

    private RunMetaIo() {
    }

    public static void write(Path runDir, RunMeta meta) {
        try {
            Files.createDirectories(runDir);
            CellStore.MAPPER.writeValue(runDir.resolve("meta.json").toFile(), meta);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static RunMeta read(Path runDir) {
        try {
            return CellStore.MAPPER.readValue(runDir.resolve("meta.json").toFile(), RunMeta.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** meta.json 과 cells.jsonl 이 모두 있는 최신 실행 디렉터리(계획 개정 1 S-I10). */
    public static Optional<Path> latestReportDir(Path buildChaos) {
        if (!Files.isDirectory(buildChaos)) {
            return Optional.empty();
        }
        try (Stream<Path> s = Files.list(buildChaos)) {
            return s.filter(Files::isDirectory)
                    .filter(p -> RUN_DIR.matcher(p.getFileName().toString()).matches())
                    .filter(p -> Files.exists(p.resolve("meta.json")) && Files.exists(p.resolve("cells.jsonl")))
                    .max(Comparator.comparing(p -> p.getFileName().toString()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** cellStore 가 같은 실행 중 최신(REQ-075). cellStore 없는 이전 meta 는 gap 저장소로 본다. */
    public static Optional<Path> latestReportDir(Path buildChaos, String cellStore) {
        if (!Files.isDirectory(buildChaos)) {
            return Optional.empty();
        }
        try (Stream<Path> s = Files.list(buildChaos)) {
            return s.filter(Files::isDirectory)
                    .filter(p -> RUN_DIR.matcher(p.getFileName().toString()).matches())
                    .filter(p -> Files.exists(p.resolve("meta.json")) && Files.exists(p.resolve("cells.jsonl")))
                    .filter(p -> read(p).storeOrGap().equals(cellStore))
                    .max(Comparator.comparing(p -> p.getFileName().toString()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Optional<RunMeta> latest(Path buildChaos, String cellStore) {
        return latestReportDir(buildChaos, cellStore).map(RunMetaIo::read);
    }

    public static Optional<RunMeta> latest(Path buildChaos) {
        return latestReportDir(buildChaos).map(RunMetaIo::read);
    }
}
