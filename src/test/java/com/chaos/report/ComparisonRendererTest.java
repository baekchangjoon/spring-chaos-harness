package com.chaos.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.Domain;
import com.chaos.config.Wiring;
import com.chaos.injector.FaultKind;
import com.chaos.injector.InjectionPoint;
import com.chaos.injector.Verification;
import com.chaos.injector.VerifyMode;
import com.chaos.plan.ScenarioId;
import com.chaos.support.Unit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Unit
class ComparisonRendererTest {

    static final String RUN = "20261130-200000-aaaa";

    static Cell cell(String inj, Wiring w, ScenarioId s, Verdict v, List<Attempt> a, Boolean flaky) {
        return new Cell(RUN, inj, w, Domain.DB, "petclinic", s, s.label(), v, true, false, "status=200 (5ms, 1B)", "i",
                "r", "sha", "t", a, flaky);
    }

    static final List<InjectorInfo> INFOS = List.of(
            new InjectorInfo("toxiproxy", "Toxiproxy", "2.11.0", InjectionPoint.NETWORK_PROXY, "TCP 스트림(프록시)",
                    VerifyMode.INDEPENDENT, EnumSet.complementOf(EnumSet.of(FaultKind.CALL_ERROR))),
            new InjectorInfo("netem", "tc/iptables", "v0.13", InjectionPoint.CONTAINER_NETNS, "패킷",
                    VerifyMode.INDEPENDENT, EnumSet.of(FaultKind.LATENCY, FaultKind.DOWN_REFUSE)),
            new InjectorInfo("cm4sb", "CM4SB", "4.0.0", InjectionPoint.IN_PROCESS, "메서드 호출",
                    VerifyMode.SELF_REPORTED, EnumSet.of(FaultKind.LATENCY, FaultKind.CALL_ERROR)));

    static List<Cell> cells() {
        Attempt a1 = Attempt.http(Verdict.RED, false, false, "TIMEOUT", 40000, false, "무한 hang");
        Attempt a2 = Attempt.http(Verdict.PASS, true, false, "200", 39000, true, "status=200");
        return List.of(
                cell("toxiproxy", Wiring.PROXIED, ScenarioId.S2, Verdict.RED, List.of(a1, a2, a2), true),
                cell("netem", Wiring.DIRECT, ScenarioId.S1, Verdict.PASS,
                        List.of(Attempt.http(Verdict.PASS, true, false, "500", 30000, false, "status=500")), false),
                cell("netem", Wiring.DIRECT, ScenarioId.S7, Verdict.NS, null, null),
                cell("cm4sb", Wiring.DIRECT, ScenarioId.S2, Verdict.PASS,
                        List.of(Attempt.http(Verdict.PASS, true, false, "200", 3010, false, "status=200")), false));
    }

    static Map<String, List<Journal.JournalEntry>> journals() {
        return Map.of(RUN, List.of(
                new Journal.JournalEntry(RUN, "s", "netem", "petclinic", "S1", FaultKind.DOWN_REFUSE, 800, 700,
                        Verification.ACTIVE, Verification.INACTIVE, null, "report", "DB", "direct", 1, "independent", null),
                new Journal.JournalEntry(RUN, "s", "cm4sb", "petclinic", null, null, 6000, 0, null, null, null,
                        "prepare", null, null, null, "self-reported", "stk")));
    }

    static final CtkResults CTK = new CtkResults(RUN, List.of(
            new CtkResults.Experiment("s2-cm4sb-latency", "completed", 3500, true, "clean")), null);

    @Test
    @DisplayName("REQ-095: 같은 입력이면 같은 바이트이고 표 1~4 가 있다")
    void deterministicFourTables() {
        String a = ComparisonRenderer.render(cells(), journals(), INFOS, CTK, List.of());
        String b = ComparisonRenderer.render(cells(), journals(), INFOS, CTK, List.of());
        assertThat(a).isEqualTo(b).contains("## 표 1.", "## 표 2.", "## 표 3.", "## 표 4.")
                .contains("| toxiproxy (proxied) | netem (direct) | cm4sb (direct) |")
                .contains("어댑터 오버헤드")
                .contains("| cm4sb | 6000 / 6000 / 6000 |")
                .contains("`cm4sb|direct|DB|petclinic|S2` | PASS |")
                .contains("해석 규칙");
    }

    @Test
    @DisplayName("REQ-095: 흔들림·경계·자기 보고·같은 규칙 표식")
    void markers() {
        String md = ComparisonRenderer.render(cells(), journals(), INFOS, CTK, List.of());
        assertThat(md).contains("RED [1/3] · TIMEOUT/200 · 39000~40000ms ⚠ ⏱")
                .contains("PASS [1/1] · 500 · 30000ms †")
                .contains("PASS [1/1] · 200 · 3010ms ⓢ")
                .contains("| NS |");
    }

    @Test
    @DisplayName("REQ-096: 사본이 없는 실행은 표 3에서 빠지고 목록에 나오며, 참조되지 않는 사본은 지워진다")
    void missingAndOrphanJournals(@TempDir Path root) throws Exception {
        String md = ComparisonRenderer.render(cells(), Map.of(), INFOS, null, List.of(RUN));
        assertThat(md).contains("저널 사본이 없어 표 3에서 빠진 실행: " + RUN).contains("CTK 결과 없음");
        Path dir = Files.createDirectories(root.resolve("docs/reports/compare-journals"));
        Files.writeString(dir.resolve(RUN + ".jsonl"), "");
        Files.writeString(dir.resolve("20200101-000000-0000.jsonl"), "");
        RenderComparisonCli.Inputs in = RenderComparisonCli.loadJournals(root, cells());
        assertThat(in.missing()).isEmpty();
        assertThat(dir.resolve("20200101-000000-0000.jsonl")).doesNotExist();
        assertThat(dir.resolve(RUN + ".jsonl")).exists();
    }

    @Test
    @DisplayName("REQ-138: 같은 이름 cm4sb 가 세 비교 설정에 있으면 표 1 에 \"설정\" 열과 세 행이 각자의 버전·unit 으로 나온다")
    void table1PerConfigInjectorRows() throws Exception {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        List<InjectorInfo> all = RenderComparisonCli.injectorInfos(root);
        List<InjectorInfo> cm4sb = all.stream().filter(i -> i.name().equals("cm4sb")).toList();
        assertThat(cm4sb).extracting(InjectorInfo::config).containsExactly("compare-analytics.yaml",
                "compare-community.yaml", "compare-petclinic.yaml");
        assertThat(cm4sb).extracting(InjectorInfo::version).containsExactly("3.2.2", "2.7.2", "4.0.0");
        String md = ComparisonRenderer.render(List.of(), Map.of(), all, null, List.of());
        String table1 = md.substring(md.indexOf("## 표 1."), md.indexOf("## 표 2."));
        assertThat(table1).contains("| 주입기 | 설정 | 도구 | 버전 |");
        for (InjectorInfo i : cm4sb) {
            assertThat(table1).contains("| cm4sb | " + i.config() + " | " + i.tool() + " | " + i.version() + " | "
                    + i.point() + " | " + i.unit().replace("|", "\\|") + " |");
        }
        assertThat(table1.lines().filter(l -> l.startsWith("| cm4sb |"))).hasSize(3);
    }

    @Test
    @DisplayName("REQ-144: 표 2 의 자원 주입기 열은 이름순이 아니라 shell-stress, chaosblade-res, stress-ng, pumba-stress 순서다")
    void resourceInjectorColumnOrder() {
        List<Cell> svc = java.util.stream.Stream.of("pumba-stress", "chaosblade-res", "stress-ng", "shell-stress")
                .map(inj -> new Cell(RUN, inj, Wiring.NA, Domain.SERVICE, "petclinic", ScenarioId.R1,
                        ScenarioId.R1.label(), Verdict.PASS, true, false, "status=200 (5ms, 1B), 부하 CPU 98%", "i", "r",
                        "sha", "t", null, null))
                .toList();
        String md = ComparisonRenderer.render(svc, Map.of(), INFOS, null, List.of());
        assertThat(md).contains("| shell-stress (n/a) | chaosblade-res (n/a) | stress-ng (n/a) | pumba-stress (n/a) |");
    }
}
