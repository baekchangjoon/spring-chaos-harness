package com.chaos.plan;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.ConfigLoader;
import com.chaos.config.Domain;
import com.chaos.config.HarnessConfig;
import com.chaos.config.Wiring;
import com.chaos.support.Unit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class RunPlannerTest {

    static final Path ROOT = Path.of(System.getProperty("user.dir")).toAbsolutePath();

    static HarnessConfig root() {
        return ConfigLoader.load(ROOT.resolve("chaos-harness.yaml"), Map.of(), ROOT);
    }

    static HarnessConfig pub() {
        return ConfigLoader.load(ROOT.resolve("config/ci-public.yaml"), Map.of(), ROOT);
    }

    static Set<String> keys(HarnessConfig cfg) {
        return RunPlanner.cells(cfg).stream().map(PlannedCell::key).collect(Collectors.toSet());
    }

    @Test
    @DisplayName("REQ-022: 루트 설정 계획 = 기준선 74키 ∪ 명시 추가 7키(합계 81)")
    void rootConfigReproducesBaselineScope() throws IOException {
        Set<String> baseline = new HashSet<>(Files.readAllLines(
                ROOT.resolve("src/test/resources/report-fixtures/baseline-keys.txt")));
        assertThat(baseline).hasSize(74);
        Set<String> extra = Set.of(
                "toxiproxy|proxied|DB|petclinic|S1b",
                "docker-pause|proxied|DB|petclinic|S1",
                "docker-pause|proxied|DB|petclinic|S1b",
                "docker-pause|proxied|DB|petclinic|S2",
                "docker-pause|proxied|DB|petclinic|S3",
                "docker-pause|proxied|DB|petclinic|S5",
                "docker-pause|direct|DB|petclinic|S1b");
        Set<String> expected = new HashSet<>(baseline);
        expected.addAll(extra);

        List<PlannedCell> cells = RunPlanner.cells(root());
        assertThat(cells).hasSize(81);
        assertThat(keys(root())).isEqualTo(expected);
    }

    @Test
    @DisplayName("REQ-022: SPI 밖 셀(S6, I*)은 주입기 축과 곱해지지 않고 고정 injector/wiring 을 갖는다")
    void spiOutsideCellsNotMultiplied() {
        List<PlannedCell> petclinic = RunPlanner.cells(root()).stream()
                .filter(c -> c.service().equals("petclinic")).toList();
        assertThat(petclinic).filteredOn(c -> c.scenario() == ScenarioId.S6).singleElement()
                .satisfies(c -> {
                    assertThat(c.injector()).isEqualTo("jdbc-side");
                    assertThat(c.wiring()).isEqualTo(Wiring.DIRECT);
                });
        assertThat(petclinic).filteredOn(c -> c.scenario() == ScenarioId.I1).singleElement()
                .satisfies(c -> {
                    assertThat(c.injector()).isEqualTo("docker-api");
                    assertThat(c.wiring()).isEqualTo(Wiring.NA);
                });
    }

    @Test
    @DisplayName("REQ-022: 실행 단위 키는 (대상, 주입기, 배선, 도메인)이고 같은 키는 시나리오 합집합으로 병합된다")
    void unitsMergeByKey() {
        List<RunUnit> petclinic = RunPlanner.plan(root()).stream()
                .filter(u -> u.target().name().equals("petclinic")).toList();
        assertThat(petclinic).extracting(RunUnit::key).containsExactly(
                "petclinic|toxiproxy|proxied|DB",
                "petclinic|docker-api|n/a|INSTANCE",
                "petclinic|docker-pause|proxied|DB",
                "petclinic|docker-pause|direct|DB");
        RunUnit toxiDb = petclinic.get(0);
        assertThat(toxiDb.scenarios()).containsExactly(
                ScenarioId.S1, ScenarioId.S2, ScenarioId.S3, ScenarioId.S5, ScenarioId.S4, ScenarioId.S6, ScenarioId.S1b);
        assertThat(petclinic.get(2).scenarios()).containsExactly(
                ScenarioId.S1, ScenarioId.S1b, ScenarioId.S2, ScenarioId.S3, ScenarioId.S5);
    }

    @Test
    @DisplayName("REQ-023: K1/K2 는 kafkaChain 대상에만 계획되고, 없으면 skip 사유가 남는다")
    void kafkaChainOnlyForConfiguredTargets() {
        assertThat(RunPlanner.kafkaChainUnits(root())).singleElement().satisfies(u -> {
            assertThat(u.target().name()).isEqualTo("analytics");
            assertThat(u.domain()).isEqualTo(Domain.KAFKA);
            assertThat(u.scenarios()).containsExactly(ScenarioId.K1, ScenarioId.K2);
        });
        assertThat(RunPlanner.plan(root())).allSatisfy(u ->
                assertThat(u.scenarios()).doesNotContain(ScenarioId.K1, ScenarioId.K2));
        assertThat(RunPlanner.skipped(root())).isEmpty();

        assertThat(RunPlanner.kafkaChainUnits(pub())).isEmpty();
        assertThat(keys(pub())).noneMatch(k -> k.endsWith("|K1") || k.endsWith("|K2"));
        assertThat(RunPlanner.skipped(pub())).containsExactlyInAnyOrder(
                "kafkaChain 대상 없음으로 K1/K2 생략", "KAFKA 대상 0건", "REDIS 대상 0건");
    }

    @Test
    @DisplayName("REQ-115: 명시 전용 SERVICE 도메인은 skipped 에 '대상 0건'으로 나오지 않는다(루트 빈 목록, ci-public 기존 목록)")
    void skippedExcludesServiceDomain() {
        assertThat(RunPlanner.skipped(root())).isEmpty();
        assertThat(RunPlanner.skipped(pub())).containsExactlyInAnyOrder(
                "kafkaChain 대상 없음으로 K1/K2 생략", "KAFKA 대상 0건", "REDIS 대상 0건");
    }

    @Test
    @DisplayName("REQ-022: 공개 설정 계획은 petclinic 17셀이다")
    void publicConfigPlansSeventeenCells() {
        assertThat(RunPlanner.cells(pub())).hasSize(17);
    }

    @Test
    @DisplayName("REQ-063: 기준선 라벨의 첫 토큰으로 시나리오 ID 를 찾는다")
    void scenarioIdFromBaselineLabel() {
        assertThat(ScenarioId.fromLabel("I3 cpu-throttle 5%")).isEqualTo(ScenarioId.I3);
        assertThat(ScenarioId.fromLabel("S1b down-blackhole")).isEqualTo(ScenarioId.S1b);
        assertThat(ScenarioId.fromLabel("K2 catch-up-after-outage")).isEqualTo(ScenarioId.K2);
    }

    @Test
    @DisplayName("K1 은 장애를 주입하지 않는 소비 체인 확인이라 requiredFault 가 없다(저널 원복 확인 대상 아님)")
    void k1HasNoInjection() {
        assertThat(ScenarioId.K1.requiredFault()).isEmpty();
        assertThat(ScenarioId.K2.requiredFault()).contains(com.chaos.injector.FaultKind.DOWN_REFUSE);
    }

    @Test
    @DisplayName("REQ-023: 같은 대상의 KAFKA runs 가 나뉘어 있어도 K1/K2 는 합집합으로 계획되고, K2 만 지정하면 K2 만 계획된다")
    void kafkaChainUnitsMergeScenarios() throws IOException {
        Path cfgFile = Files.createTempFile("chain", ".yaml");
        String base = Files.readString(ROOT.resolve("chaos-harness.yaml"));
        String runs = base.substring(base.indexOf("runs:"));
        String split = base.replace(runs, """
                runs:
                  - { targets: [analytics], injectors: [toxiproxy], domains: [KAFKA], scenarios: [S1, K1] }
                  - { targets: [analytics], injectors: [toxiproxy], domains: [KAFKA], scenarios: [K2] }
                """);
        Files.writeString(cfgFile, split);
        assertThat(RunPlanner.kafkaChainUnits(ConfigLoader.load(cfgFile, Map.of(), ROOT))).singleElement()
                .extracting(RunUnit::scenarios).isEqualTo(List.of(ScenarioId.K1, ScenarioId.K2));
        String k2only = base.replace(runs, """
                runs:
                  - { targets: [analytics], injectors: [toxiproxy], domains: [KAFKA], scenarios: [S1, K2] }
                """);
        Files.writeString(cfgFile, k2only);
        assertThat(RunPlanner.kafkaChainUnits(ConfigLoader.load(cfgFile, Map.of(), ROOT))).singleElement()
                .extracting(RunUnit::scenarios).isEqualTo(List.of(ScenarioId.K2));
        Files.delete(cfgFile);
    }

    @Test
    @DisplayName("REQ-074: 같은 단위로 병합되는 runs 항목의 repeat 는 시나리오별 최댓값이다")
    void repeatPerScenarioMergedByMax() throws IOException {
        Path f = Files.createTempFile("repeat", ".yaml");
        Files.writeString(f, """
                version: 1
                report: { cellStore: docs/reports/compare-cells.json, gapReport: false, keepJournals: true }
                targets:
                  - name: petclinic
                    image: chaos-petclinic:local
                    port: 8080
                    profile: mysql
                    health: /h
                    baseline: /b
                    stimulus: /s
                    db: { kind: mysql, schema: petclinic }
                injectors:
                  toxiproxy: { type: toxiproxy }
                runs:
                  - { targets: [petclinic], injectors: [toxiproxy], domains: [DB], scenarios: [S1, S2], repeat: { S2: 2 } }
                  - { targets: [petclinic], injectors: [toxiproxy], domains: [DB], scenarios: [S2], repeat: { S2: 3 } }
                """);
        try {
            List<RunUnit> units = RunPlanner.plan(ConfigLoader.load(f, Map.of(), ROOT));
            assertThat(units).hasSize(1);
            assertThat(units.get(0).repeatOf(ScenarioId.S2)).isEqualTo(3);
            assertThat(units.get(0).repeatOf(ScenarioId.S1)).isEqualTo(1);
        } finally {
            Files.deleteIfExists(f);
        }
    }

    @Test
    @DisplayName("REQ-078: S0·S7 은 DB 기본 시나리오에 없다")
    void defaultsExcludeS0S7() {
        assertThat(ScenarioId.defaults(com.chaos.config.Domain.DB)).doesNotContain(ScenarioId.S0, ScenarioId.S7);
        assertThat(RunPlanner.cells(root())).extracting(PlannedCell::scenario)
                .doesNotContain(ScenarioId.S0, ScenarioId.S7);
    }

    @Test
    @DisplayName("REQ-093: 비교 설정 계획은 56셀이고 예상 NS 는 설계 6.1 표의 24키다")
    void compareConfigPlans56CellsWithExpectedNs() {
        HarnessConfig cfg = ConfigLoader.load(ROOT.resolve("config/compare-petclinic.yaml"), Map.of(), ROOT);
        List<PlannedCell> cells = RunPlanner.cells(cfg);
        assertThat(cells).hasSize(56);
        Set<String> ns = new HashSet<>();
        for (PlannedCell pc : cells) {
            var need = pc.scenario().requiredFault();
            if (need.isPresent() && !com.chaos.injector.Injectors.create(pc.injector(), cfg)
                    .supported(com.chaos.support.Dependency.DB).contains(need.get())) {
                ns.add(pc.injector() + "|" + pc.scenario().id());
            }
        }
        Set<String> expected = new HashSet<>();
        Map<String, List<String>> table = Map.of(
                "toxiproxy", List.of("S7"), "netem", List.of("S7"),
                "pumba", List.of("S1", "S3", "S5", "S7"), "chaosblade-net", List.of("S1", "S3", "S5", "S7"),
                "chaosblade-jvm", List.of("S1", "S1b", "S3", "S5"), "cm4sb", List.of("S1", "S1b", "S3", "S5"),
                "docker-pause", List.of("S1", "S2", "S3", "S4", "S5", "S7"));
        table.forEach((inj, ss) -> ss.forEach(s -> expected.add(inj + "|" + s)));
        assertThat(expected).hasSize(24);
        assertThat(ns).isEqualTo(expected);
        assertThat(cells).filteredOn(c -> !c.injector().equals("toxiproxy") && !c.injector().equals("docker-pause"))
                .allMatch(c -> c.wiring() == com.chaos.config.Wiring.DIRECT);
    }

    /** SERVICE 자원 주입기 n 개(이름 res1..resN)와 R1·R2 runs 를 가진 비교 설정. */
    static HarnessConfig serviceConfig(int n) throws IOException {
        StringBuilder y = new StringBuilder();
        y.append("version: 1\n")
                .append("report: { cellStore: docs/reports/compare-cells.json, gapReport: false, keepJournals: true }\n")
                .append("targets:\n")
                .append("  - { name: petclinic, image: chaos-petclinic:local, port: 8080, profile: mysql, health: /h,")
                .append(" baseline: /b, stimulus: /s, db: { kind: mysql, schema: petclinic } }\n")
                .append("injectors:\n")
                .append("  toxiproxy: { type: toxiproxy }\n");
        StringBuilder names = new StringBuilder();
        for (int i = 1; i <= n; i++) {
            y.append("  res").append(i).append(": { type: command, injectionPoint: CONTAINER_RUNTIME, unit: u,")
                    .append(" verifyMode: independent, selfTest: resource, faults: {")
                    .append(" CPU_SATURATE: { inject: [x, \"${chaos.service.container}\", \"${chaos.fault.workers}\"], recover: [x] },")
                    .append(" MEM_PRESSURE: unsupported, DOWN_REFUSE: unsupported, DOWN_BLACKHOLE: unsupported,")
                    .append(" LATENCY: unsupported, RESET: unsupported, TIMEOUT: unsupported, BANDWIDTH: unsupported,")
                    .append(" CALL_ERROR: unsupported } }\n");
            names.append(i == 1 ? "" : ", ").append("res").append(i);
        }
        y.append("runs:\n")
                .append("  - { targets: [petclinic], injectors: [toxiproxy], domains: [DB], scenarios: [S1] }\n")
                .append("  - { targets: [petclinic], injectors: [").append(names)
                .append("], domains: [SERVICE], scenarios: [R1, R2], repeat: { R1: 3, R2: 3 } }\n");
        Path f = Files.createTempFile("service", ".yaml");
        Files.writeString(f, y.toString());
        try {
            return ConfigLoader.load(f, Map.of(), ROOT);
        } finally {
            Files.deleteIfExists(f);
        }
    }

    @Test
    @DisplayName("REQ-114: 주입기 4종 × R1 은 단위 wiring NA 이고 셀 키 <inj>|n/a|SERVICE|petclinic|R1 4개가 서로 다르다")
    void serviceUnitsHaveNaWiringAndDistinctKeys() throws IOException {
        HarnessConfig cfg = serviceConfig(4);
        List<RunUnit> svc = RunPlanner.plan(cfg).stream().filter(u -> u.domain() == Domain.SERVICE).toList();
        assertThat(svc).hasSize(4).allSatisfy(u -> {
            assertThat(u.wiring()).isEqualTo(Wiring.NA);
            assertThat(u.scenarios()).containsExactly(ScenarioId.R1, ScenarioId.R2);
            assertThat(u.repeatOf(ScenarioId.R1)).isEqualTo(3);
        });
        Set<String> r1 = RunPlanner.cells(cfg).stream().filter(c -> c.scenario() == ScenarioId.R1)
                .map(PlannedCell::key).collect(Collectors.toSet());
        assertThat(r1).containsExactlyInAnyOrder("res1|n/a|SERVICE|petclinic|R1", "res2|n/a|SERVICE|petclinic|R1",
                "res3|n/a|SERVICE|petclinic|R1", "res4|n/a|SERVICE|petclinic|R1");
        assertThat(RunPlanner.skipped(cfg)).noneMatch(s -> s.contains("SERVICE"));
    }
}
