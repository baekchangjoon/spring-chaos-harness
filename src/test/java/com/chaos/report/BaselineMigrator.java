package com.chaos.report;

import com.chaos.config.Domain;
import com.chaos.config.Wiring;
import com.chaos.plan.RunPlanner;
import com.chaos.plan.ScenarioId;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 2026-08-10(f2e996b) 7열 리포트를 셀로 이관한다(REQ-040). 일회성 도구 — 산출물은
 * 불변 스냅샷 docs/reports/baseline-2026-08-10.json 과 병합 저장소 docs/reports/gap-cells.json.
 */
public final class BaselineMigrator {

    public static final String RUN_ID = "baseline-2026-08-10";

    private BaselineMigrator() {
    }

    public static List<Cell> migrate(Path baselineMd) throws IOException {
        List<Cell> out = new ArrayList<>();
        for (String line : Files.readAllLines(baselineMd)) {
            if (!line.startsWith("| ") || line.startsWith("| 도메인")) {
                continue;
            }
            String[] c = line.split("\\|", -1);
            String domain = c[1].trim();
            String service = c[2].trim();
            String label = c[3].trim();
            boolean min = c[5].contains("✅");
            boolean ideal = c[6].contains("✅");
            String evidence = c[7].trim();
            ScenarioId s = ScenarioId.fromLabel(label);
            String injector;
            Wiring wiring;
            if (s == ScenarioId.S6) {
                injector = RunPlanner.JDBC_SIDE;
                wiring = Wiring.DIRECT;
            } else if (s.domains().contains(Domain.INSTANCE)) {
                injector = RunPlanner.DOCKER_API;
                wiring = Wiring.NA;
            } else {
                injector = "toxiproxy";
                wiring = Wiring.PROXIED;
            }
            Verdict v = evidence.startsWith("N/A:") ? Verdict.NA : (min ? Verdict.PASS : Verdict.RED);
            out.add(new Cell(RUN_ID, injector, wiring, Domain.valueOf(domain), service, s, label, v, min, ideal,
                    evidence, "unknown", "unknown", "f2e996b", "2026-08-10T00:00:00Z"));
        }
        return out;
    }

    /** args: [baselineMd] (기본 docs/reports/2026-08-10-baseline.md). 루트는 시스템 속성 chaos.root. */
    public static void main(String[] args) throws IOException {
        Path root = com.chaos.config.ConfigLoader.rootDir();
        Path md = root.resolve(args.length > 0 ? args[0] : "docs/reports/2026-08-10-baseline.md");
        List<Cell> cells = migrate(md);
        Path snapshot = root.resolve("docs/reports/baseline-2026-08-10.json");
        CellStore snap = new CellStore();
        snap.merge(cells);
        snap.save(snapshot);
        Path storeFile = root.resolve("docs/reports/gap-cells.json");
        CellStore store = CellStore.load(storeFile);
        store.merge(cells.stream().filter(c -> store.cells().stream().noneMatch(x -> x.key().equals(c.key()))).toList());
        store.save(storeFile);
        System.out.println("baseline migrated: " + cells.size() + " cells → " + snapshot + ", " + storeFile);
    }
}
