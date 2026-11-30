package com.chaos.report;

import com.chaos.config.CommandInjectorConfig;
import com.chaos.config.FaultCommandConfig;
import com.chaos.config.HarnessConfig;
import com.chaos.config.InjectorConfig;
import com.chaos.config.Wiring;
import com.chaos.injector.FaultKind;
import com.chaos.injector.Injectors;
import com.chaos.injector.Verification;
import com.chaos.plan.PlannedCell;
import com.chaos.plan.RunPlanner;
import com.chaos.plan.ScenarioId;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 리포트 실행 산출물 검사(REQ-059). 게이트 밖이며 위반이 있으면 verifyReport 가 실패한다.
 * 검사 범위는 계획 개정 1 I5·S-I11 대로 한정한다.
 */
public final class ReportVerifier {

    /** HttpProbe.Result.evidence 의 세 형태(접미 표식 허용). */
    static final Pattern EVIDENCE = Pattern.compile("^(status=\\d+ \\(\\d+ms, \\d+B\\)|무한 hang|연결 실패\\[).*");

    static final Set<ScenarioId> HTTP_EVIDENCE = EnumSet.of(
            ScenarioId.S0, ScenarioId.S1, ScenarioId.S1b, ScenarioId.S2, ScenarioId.S3, ScenarioId.S6, ScenarioId.S7);

    private ReportVerifier() {
    }

    public static List<String> verify(Path runDir, HarnessConfig cfg) {
        List<String> v = new ArrayList<>();
        if (!Files.exists(runDir.resolve("meta.json")) || !Files.exists(runDir.resolve("cells.jsonl"))) {
            return List.of("산출물 없음: " + runDir + " (chaosReport 를 먼저 실행한다)");
        }
        RunMeta meta = RunMetaIo.read(runDir);
        List<Cell> cells = readCells(runDir.resolve("cells.jsonl"));
        List<Journal.JournalEntry> journal = FileJournal.read(runDir.resolve("journal.jsonl"));

        // 1. skip 사유(REQ-023/060)
        for (String s : RunPlanner.skipped(cfg)) {
            if (!meta.skipped().contains(s)) {
                v.add("meta.skipped 에 생략 사유 없음: " + s);
            }
        }

        // 2. 계획된 셀이 모두 이번 실행에 있다(REQ-022/030)
        Map<String, Cell> byKey = new HashMap<>();
        cells.forEach(c -> byKey.put(c.key(), c));
        for (PlannedCell pc : RunPlanner.cells(cfg)) {
            if (!byKey.containsKey(pc.key())) {
                v.add((pc.wiring() == Wiring.DIRECT && pc.scenario().viaSpi() ? "direct 셀 누락: " : "계획된 셀 누락: ")
                        + pc.key());
            }
        }

        Map<String, Set<FaultKind>> supported = new HashMap<>();
        for (String name : cfg.injectors().keySet()) {
            supported.put(name, Injectors.create(name, cfg).supported(com.chaos.support.Dependency.DB));
        }

        for (Cell c : cells) {
            boolean judged = c.verdict() == Verdict.PASS || c.verdict() == Verdict.RED;
            // 3. 지원/미지원과 N/S 의 일치(REQ-027)
            Optional<FaultKind> need = c.scenario().requiredFault();
            Set<FaultKind> sup = supported.get(c.injector());
            if (need.isPresent() && sup != null) {
                boolean isSupported = sup.contains(need.get());
                if (isSupported && c.verdict() == Verdict.NS) {
                    v.add("지원하는 장애인데 N/S: " + c.key());
                }
                if (!isSupported && c.verdict() != Verdict.NS) {
                    v.add("미지원 장애인데 N/S 가 아님(" + c.scenario().id() + "): " + c.key());
                }
            }
            // 4. 근거 형식(REQ-028) — HttpProbe 근거를 쓰는 시나리오의 판정 셀만
            if (judged && HTTP_EVIDENCE.contains(c.scenario()) && !EVIDENCE.matcher(c.evidence()).matches()) {
                v.add("근거 형식 불일치: " + c.key() + " → " + c.evidence());
            }
            // 5. 원복 확인(REQ-036) — 실제 주입이 일어난 판정 SPI 셀
            if (judged && c.scenario().viaSpi() && cfg.injectors().containsKey(c.injector())) {
                Optional<Journal.JournalEntry> e = journal.stream()
                        .filter(j -> "report".equals(j.source()) && c.injector().equals(j.injector())
                                && c.service().equals(j.target()) && c.scenario().id().equals(j.scenarioId()))
                        .findFirst();
                if (e.isEmpty()) {
                    v.add("저널에 verifyClean 기록 없음: " + c.key());
                } else if (!cleanOk(e.get().verifyClean(), cfg.injectors().get(c.injector()), need.orElse(null))) {
                    v.add("verifyClean 이 허용값이 아님(" + e.get().verifyClean() + "): " + c.key());
                }
            }
            // 6. 출처(REQ-038)
            for (String f : new String[]{c.runId(), c.injector(), c.imageId(), c.sourceRev(), c.harnessSha(), c.timestamp()}) {
                if (f == null || f.isBlank()) {
                    v.add("출처 필드 누락: " + c.key());
                    break;
                }
            }
        }

        // 7. 쓰인 설정 주입기의 저널 요약(REQ-042)
        Set<String> used = new HashSet<>();
        cells.forEach(c -> {
            if (cfg.injectors().containsKey(c.injector())) {
                used.add(c.injector());
            }
        });
        for (String inj : used) {
            if (!Files.exists(cfg.root().resolve("docs/injector-journal/" + inj + ".md"))) {
                v.add("저널 요약 없음: docs/injector-journal/" + inj + ".md");
            }
        }
        return v;
    }

    /** toxiproxy 는 INACTIVE 만, command 는 verify 없는 항목에 한해 UNVERIFIED 도 허용(S-I11). */
    private static boolean cleanOk(Verification vc, InjectorConfig ic, FaultKind kind) {
        if (vc == Verification.INACTIVE) {
            return true;
        }
        if (vc == Verification.UNVERIFIED && ic instanceof CommandInjectorConfig cmd && kind != null) {
            return cmd.faults().getOrDefault(kind, Optional.empty()).map(FaultCommandConfig::verify).isEmpty();
        }
        return false;
    }

    static List<Cell> readCells(Path jsonl) {
        List<Cell> out = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(jsonl)) {
                if (!line.isBlank()) {
                    out.add(CellStore.MAPPER.readValue(line, Cell.class));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }
}
