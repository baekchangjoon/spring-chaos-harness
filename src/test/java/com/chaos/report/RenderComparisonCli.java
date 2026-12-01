package com.chaos.report;

import com.chaos.config.ConfigLoader;
import com.chaos.config.HarnessConfig;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Gradle renderComparison 진입점(REQ-095·096): 비교 저장소 → docs/tool-comparison/matrix.md. */
public final class RenderComparisonCli {

    private RenderComparisonCli() {
    }

    record Inputs(Map<String, List<Journal.JournalEntry>> journals, List<String> missing) {
    }

    public static void main(String[] args) throws IOException {
        HarnessConfig cfg = ConfigLoader.loadDefault();
        Path root = cfg.root();
        List<Cell> cells = CellStore.load(root.resolve(cfg.report().cellStore())).cells();
        Inputs in = loadJournals(root, cells);
        Path ctkFile = root.resolve("docs/reports/ctk-results.json");
        CtkResults ctk = Files.exists(ctkFile) ? CellStore.MAPPER.readValue(ctkFile.toFile(), CtkResults.class) : null;
        Path out = root.resolve("docs/tool-comparison/matrix.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, ComparisonRenderer.render(cells, in.journals(), injectorInfos(root), ctk, in.missing()));
        System.out.println("comparison rendered: " + out);
    }

    /** 커밋된 입력으로 렌더링(부작용 없음 — 고아 사본을 지우지 않는다). DocDriftTest 가 matrix.md 와 대조한다. */
    public static String renderCommitted(Path root) throws IOException {
        List<Cell> cells = CellStore.load(root.resolve("docs/reports/compare-cells.json")).cells();
        Inputs in = loadJournals(root, cells, false);
        Path ctkFile = root.resolve("docs/reports/ctk-results.json");
        CtkResults ctk = Files.exists(ctkFile) ? CellStore.MAPPER.readValue(ctkFile.toFile(), CtkResults.class) : null;
        return ComparisonRenderer.render(cells, in.journals(), injectorInfos(root), ctk, in.missing());
    }

    /**
     * config/compare-*.yaml 전부의 주입기 정의. (설정 파일, 주입기)마다 하나다 — 같은 이름도 설정마다 버전·unit 이 다를 수 있다
     * (REQ-138). 순서는 파일 이름순, 파일 안에서는 주입기 이름순.
     */
    static List<InjectorInfo> injectorInfos(Path root) throws IOException {
        List<InjectorInfo> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(root.resolve("config"))) {
            for (Path f : s.filter(p -> p.getFileName().toString().matches("compare-.*\\.yaml")).sorted().toList()) {
                HarnessConfig c = ConfigLoader.load(f, System.getenv(), root);
                new TreeMap<>(c.injectors()).forEach((n, ic) -> out.add(InjectorInfo.of(n, ic, c)));
            }
        }
        return List.copyOf(out);
    }

    /** 셀의 runId 별 저널 사본을 읽고, 없는 것은 목록으로, 참조되지 않는 사본은 지운다(REQ-096). */
    static Inputs loadJournals(Path root, List<Cell> cells) {
        return loadJournals(root, cells, true);
    }

    static Inputs loadJournals(Path root, List<Cell> cells, boolean deleteOrphans) {
        Path dir = root.resolve("docs/reports/compare-journals");
        Set<String> runs = cells.stream().map(Cell::runId).collect(Collectors.toCollection(java.util.TreeSet::new));
        Map<String, List<Journal.JournalEntry>> journals = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (String r : runs) {
            Path f = dir.resolve(r + ".jsonl");
            if (Files.exists(f)) {
                journals.put(r, FileJournal.read(f));
            } else {
                missing.add(r);
            }
        }
        if (deleteOrphans && Files.isDirectory(dir)) {
            try (Stream<Path> s = Files.list(dir)) {
                for (Path f : s.toList()) {
                    String n = f.getFileName().toString();
                    if (n.endsWith(".jsonl") && !runs.contains(n.substring(0, n.length() - 6))) {
                        Files.delete(f);
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return new Inputs(journals, missing);
    }
}
