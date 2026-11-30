package com.chaos.report;

import com.chaos.config.ConfigLoader;
import com.chaos.config.HarnessConfig;
import com.chaos.config.TargetConfig;
import com.chaos.plan.PlannedCell;
import com.chaos.plan.RunPlanner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Gradle renderReport 진입점: 설정 + 저장소 + 기준선 → docs/resilience-gap-report.md. */
public final class RenderReportCli {

    private RenderReportCli() {
    }

    public static void main(String[] args) throws IOException {
        HarnessConfig cfg = ConfigLoader.loadDefault();
        Path root = cfg.root();
        Files.writeString(root.resolve("docs/resilience-gap-report.md"), render(cfg));
        System.out.println("report rendered: " + root.resolve("docs/resilience-gap-report.md"));
    }

    /** chaosReport 마지막 단계와 renderReport 가 같은 결과를 내도록 렌더링 경로를 하나로 둔다. */
    public static String render(HarnessConfig cfg) throws IOException {
        Path root = cfg.root();
        CellStore store = CellStore.load(root.resolve("docs/reports/gap-cells.json"));
        Path baseFile = root.resolve("docs/reports/baseline-2026-08-10.json");
        Map<String, Cell> baseline = new LinkedHashMap<>();
        if (Files.exists(baseFile)) {
            CellStore.readCells(baseFile).forEach(c -> baseline.put(c.key(), c));
        }
        Set<String> planned = RunPlanner.cells(cfg).stream().map(PlannedCell::key).collect(Collectors.toSet());
        Set<String> targets = cfg.targets().stream().map(TargetConfig::name).collect(Collectors.toSet());
        RunMeta meta = RunMetaIo.latest(root.resolve("build/chaos"))
                .orElse(new RunMeta("-", root.relativize(cfg.file()).toString(), "-", RunPlanner.skipped(cfg)));
        Path notesFile = root.resolve("docs/reports/notes.md");
        Optional<String> notes = Files.exists(notesFile) ? Optional.of(Files.readString(notesFile)) : Optional.empty();
        return ReportRenderer.render(store, targets, baseline, planned, meta, notes);
    }
}
