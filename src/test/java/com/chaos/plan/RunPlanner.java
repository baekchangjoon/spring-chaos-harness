package com.chaos.plan;

import com.chaos.config.Domain;
import com.chaos.config.HarnessConfig;
import com.chaos.config.RunConfig;
import com.chaos.config.TargetConfig;
import com.chaos.config.Wiring;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 설정의 runs 를 실행 단위로 펼친다(설계 5.3·5.4, 계획 개정 1 I10·G-I2).
 *
 * <ul>
 *   <li>같은 (대상, 주입기, 배선, 도메인) 키의 runs 항목은 시나리오 합집합으로 병합한다.</li>
 *   <li>S6(jdbc-side)은 대상당 첫 DB 단위에만 둔다 — 주입기 축과 곱하지 않는다.</li>
 *   <li>INSTANCE 는 대상당 단위 1개다(주입기 docker-api).</li>
 *   <li>K1/K2 는 {@link #kafkaChainUnits} 로 분리한다(실행 주체는 KafkaChainScenarioTest).</li>
 * </ul>
 */
public final class RunPlanner {

    public static final String JDBC_SIDE = "jdbc-side";
    public static final String DOCKER_API = "docker-api";

    private static final Set<ScenarioId> CHAIN = EnumSet.of(ScenarioId.K1, ScenarioId.K2);

    private RunPlanner() {
    }

    public static List<RunUnit> plan(HarnessConfig cfg) {
        Map<String, Builder> units = new LinkedHashMap<>();
        Set<String> s6Owner = new LinkedHashSet<>();
        for (RunConfig r : cfg.runs()) {
            for (String tn : r.targets()) {
                TargetConfig t = cfg.target(tn);
                for (Domain d : sorted(r.domains())) {
                    List<ScenarioId> wanted = scenariosFor(r, d);
                    if (d == Domain.INSTANCE) {
                        add(units, t, DOCKER_API, Wiring.NA, d, wanted, r.repeat());
                        continue;
                    }
                    for (String inj : r.injectors()) {
                        List<ScenarioId> sc = new ArrayList<>(wanted);
                        if (sc.contains(ScenarioId.S6) && !s6Owner.add(t.name())) {
                            sc.remove(ScenarioId.S6); // 대상당 한 번만
                        }
                        add(units, t, inj, r.wiringFor(d), d, sc, r.repeat());
                    }
                }
            }
        }
        return units.values().stream().map(Builder::build).filter(u -> !u.scenarios().isEmpty()).toList();
    }

    /** kafkaChain 을 가진 대상의 K1/K2 단위. 주입기·배선은 그 대상이 처음 나오는 KAFKA runs 항목을 따른다. */
    public static List<RunUnit> kafkaChainUnits(HarnessConfig cfg) {
        Map<String, RunUnit> first = new LinkedHashMap<>();
        Map<String, Set<ScenarioId>> scenarios = new LinkedHashMap<>();
        for (RunConfig r : cfg.runs()) {
            if (!r.domains().contains(Domain.KAFKA)) {
                continue;
            }
            List<ScenarioId> sc = r.scenarios() == null
                    ? List.of(ScenarioId.K1, ScenarioId.K2)
                    : r.scenarios().stream().filter(CHAIN::contains).toList();
            for (String tn : r.targets()) {
                TargetConfig t = cfg.target(tn);
                if (t.kafkaChain() != null && !sc.isEmpty()) {
                    // 주입기·배선은 첫 항목을 따르고, 시나리오는 합집합(plan() 과 같은 병합 규칙)
                    first.putIfAbsent(tn, new RunUnit(t, r.injectors().get(0), r.wiringFor(Domain.KAFKA), Domain.KAFKA, sc));
                    scenarios.computeIfAbsent(tn, k -> EnumSet.noneOf(ScenarioId.class)).addAll(sc);
                }
            }
        }
        return first.values().stream()
                .map(u -> new RunUnit(u.target(), u.injector(), u.wiring(), u.domain(),
                        List.copyOf(scenarios.get(u.target().name()))))
                .toList();
    }

    /** 계획된 전체 셀(일반 단위 + 체인 단위). 같은 키는 처음 것을 유지한다. */
    public static List<PlannedCell> cells(HarnessConfig cfg) {
        List<RunUnit> all = new ArrayList<>(plan(cfg));
        all.addAll(kafkaChainUnits(cfg));
        return cells(all);
    }

    public static List<PlannedCell> cells(List<RunUnit> units) {
        Map<String, PlannedCell> out = new LinkedHashMap<>();
        for (RunUnit u : units) {
            for (ScenarioId s : u.scenarios()) {
                PlannedCell c = cellOf(u, s);
                out.putIfAbsent(c.key(), c);
            }
        }
        return List.copyOf(out.values());
    }

    /**
     * 단위의 시나리오가 실제로 기록될 셀(SPI 밖 시나리오는 고정 injector/wiring). SERVICE 단위는 주입기마다 셀 키가
     * 달라야 하므로 단위의 주입기와 NA 배선을 그대로 쓴다(3단계 설계 5.1).
     */
    public static PlannedCell cellOf(RunUnit u, ScenarioId s) {
        if (s == ScenarioId.S6) {
            return new PlannedCell(JDBC_SIDE, Wiring.DIRECT, u.domain(), u.target().name(), s);
        }
        if (s.domains().contains(Domain.INSTANCE)) {
            return new PlannedCell(DOCKER_API, Wiring.NA, u.domain(), u.target().name(), s);
        }
        return new PlannedCell(u.injector(), u.wiring(), u.domain(), u.target().name(), s);
    }

    /** 실행 계획상 생략되는 것의 사유(meta.json skipped[] 와 콘솔에 남긴다, REQ-023·060). */
    public static List<String> skipped(HarnessConfig cfg) {
        List<String> out = new ArrayList<>();
        if (kafkaChainUnits(cfg).isEmpty()) {
            out.add("kafkaChain 대상 없음으로 K1/K2 생략");
        }
        List<RunUnit> units = plan(cfg);
        for (Domain d : Domain.values()) {
            if (d == Domain.SERVICE) {
                continue; // 명시 전용 도메인 — "대상 0건" 보고에서 뺀다(REQ-115)
            }
            if (units.stream().noneMatch(u -> u.domain() == d)) {
                out.add(d + " 대상 0건");
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- internals

    private static List<Domain> sorted(Set<Domain> ds) {
        return EnumSet.copyOf(ds).stream().toList();
    }

    private static List<ScenarioId> scenariosFor(RunConfig r, Domain d) {
        List<ScenarioId> base = r.scenarios() == null ? ScenarioId.defaults(d) : r.scenarios();
        return base.stream().filter(s -> s.domains().contains(d) && !CHAIN.contains(s)).toList();
    }

    private static void add(Map<String, Builder> units, TargetConfig t, String inj, Wiring w, Domain d,
                            List<ScenarioId> sc, Map<ScenarioId, Integer> repeat) {
        Builder b = units.computeIfAbsent(t.name() + "|" + inj + "|" + w.display() + "|" + d,
                k -> new Builder(t, inj, w, d));
        b.scenarios.addAll(sc);
        // 같은 단위로 병합되는 runs 항목의 반복 수는 시나리오별 최댓값(REQ-074)
        repeat.forEach((s, n) -> {
            if (sc.contains(s)) {
                b.repeat.merge(s, n, Math::max);
            }
        });
    }

    private static final class Builder {
        final TargetConfig target;
        final String injector;
        final Wiring wiring;
        final Domain domain;
        final LinkedHashSet<ScenarioId> scenarios = new LinkedHashSet<>();
        final Map<ScenarioId, Integer> repeat = new java.util.EnumMap<>(ScenarioId.class);

        Builder(TargetConfig target, String injector, Wiring wiring, Domain domain) {
            this.target = target;
            this.injector = injector;
            this.wiring = wiring;
            this.domain = domain;
        }

        RunUnit build() {
            // SERVICE 단위는 설정 순서와 무관하게 ScenarioId 순서(R1 → R2)로 실행한다(REQ-146, 설계 10.3)
            List<ScenarioId> order = domain == Domain.SERVICE
                    ? scenarios.stream().sorted().toList() : List.copyOf(scenarios);
            return new RunUnit(target, injector, wiring, domain, order, Map.copyOf(repeat));
        }
    }
}
