package com.chaos.scenario;

import com.chaos.config.ConfigLoader;
import com.chaos.config.Domain;
import com.chaos.config.HarnessConfig;
import com.chaos.config.Wiring;
import com.chaos.injector.FaultInjector;
import com.chaos.injector.Injectors;
import com.chaos.plan.RunPlanner;
import com.chaos.plan.RunUnit;
import com.chaos.plan.ScenarioId;
import com.chaos.report.Cell;
import com.chaos.report.RunContext;
import com.chaos.report.Verdict;
import com.chaos.support.ChaosStack;
import com.chaos.support.Dependency;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/** 시나리오 테스트 클래스 공용: 계획에서 도메인 단위를 고르고, 스택을 띄워 셀을 기록한다. */
public final class ScenarioClassSupport {

    private ScenarioClassSupport() {
    }

    public static HarnessConfig config() {
        return ConfigLoader.loadDefault();
    }

    /** 이 도메인의 실행 단위. 0건이면 빈 목록(skip 사유는 meta.json 에 RunPlanner.skipped 로 남는다). */
    public static List<RunUnit> units(Domain d) {
        return RunPlanner.plan(config()).stream().filter(u -> u.domain() == d).toList();
    }

    /** 단위의 스택을 띄워 body 를 실행하고 셀을 기록한다. 기동 실패는 INVALID 셀로 남기고 예외를 다시 던진다. */
    public static int execute(RunUnit unit, BiFunction<ChaosStack, StackScenarioEnv, List<Cell>> body) {
        RunContext ctx = RunContext.current();
        FaultInjector injector = unit.domain().viaSpi() ? Injectors.create(unit.injector(), config()) : null;
        Map<Dependency, Wiring> wiring = stackWiring(unit);
        try (ChaosStack stack = ChaosStack.forTarget(unit.target(), wiring, injector)) {
            try {
                stack.start();
            } catch (RuntimeException e) {
                for (ScenarioId s : unit.scenarios()) {
                    ctx.add(ScenarioRunner.cell(unit, s, Verdict.INVALID, false, false,
                            "INVALID(스택 기동 실패: " + e.getClass().getSimpleName() + ")", "none", "unknown", ctx));
                }
                throw e;
            }
            StackScenarioEnv env = new StackScenarioEnv(stack);
            List<Cell> cells;
            try {
                cells = body.apply(stack, env);
            } catch (RuntimeException e) {
                // 본문 예외로 계획된 셀이 사라지지 않게 한다(설계 반목표). 테스트는 실패로 남긴다.
                cellsOnBodyFailure(unit, e, ctx).forEach(ctx::add);
                throw e instanceof PartialCellsException p ? p.cause() : e;
            }
            cells.forEach(ctx::add);
            return cells.size();
        }
    }

    /**
     * 단위의 스택 배선 맵. SERVICE 단위는 DB 를 direct 로 둬 프록시가 자원 장애 측정에 끼어들지 않게 한다
     * (3단계 설계 5.1, REQ-116). INSTANCE 는 배선이 없다.
     */
    static Map<Dependency, Wiring> stackWiring(RunUnit unit) {
        if (unit.domain() == Domain.SERVICE) {
            return Map.of(Dependency.DB, Wiring.DIRECT);
        }
        return unit.domain().viaSpi() && unit.wiring() != Wiring.NA
                ? Map.of(unit.domain().dependency(), unit.wiring()) : Map.of();
    }

    /** SPI 단위의 기본 실행(ScenarioRunner). 기록한 셀 수를 돌려준다(계획된 시나리오 수와 같아야 한다). */
    public static int runSpi(RunUnit unit) {
        return execute(unit, (stack, env) -> ScenarioRunner.run(unit, env, RunContext.current(),
                config().report().isCompare(), config().defaults().probeTimeoutSeconds()));
    }

    /**
     * 본문이 일부 셀을 측정한 뒤 예외로 끝났음을 알린다(예: KafkaChain 의 K1 뒤 K2 단계 오류). 측정한 셀은 보존된다.
     */
    public static final class PartialCellsException extends RuntimeException {
        private final transient List<Cell> recorded;

        public PartialCellsException(List<Cell> recorded, RuntimeException cause) {
            super(cause.getMessage(), cause);
            this.recorded = List.copyOf(recorded);
        }

        public List<Cell> recorded() {
            return recorded;
        }

        public RuntimeException cause() {
            return (RuntimeException) getCause();
        }
    }

    /** 본문 예외 시 남길 셀: 본문이 넘긴 측정 셀(있으면) + 나머지 계획 시나리오는 INVALID(시나리오 실행 오류). */
    static List<Cell> cellsOnBodyFailure(RunUnit unit, RuntimeException e, RunContext ctx) {
        if (e instanceof PartialCellsException p) {
            return fillMissing(unit, p.recorded(), "시나리오 실행 오류: " + p.cause().getClass().getSimpleName(), ctx);
        }
        return fillMissing(unit, List.of(), "시나리오 실행 오류: " + e.getClass().getSimpleName(), ctx);
    }

    /** 기록된 셀에 없는 계획 시나리오를 INVALID(reason) 셀로 채운다(계획 순서 유지). */
    public static List<Cell> fillMissing(RunUnit unit, List<Cell> recorded, String reason, RunContext ctx) {
        java.util.Set<ScenarioId> done = new java.util.HashSet<>();
        recorded.forEach(c -> done.add(c.scenario()));
        List<Cell> out = new java.util.ArrayList<>(recorded);
        for (ScenarioId s : unit.scenarios()) {
            if (!done.contains(s)) {
                out.add(ScenarioRunner.cell(unit, s, Verdict.INVALID, false, false, "INVALID(" + reason + ")",
                        "none", "unknown", ctx));
            }
        }
        out.sort(java.util.Comparator.comparingInt(c -> unit.scenarios().indexOf(c.scenario())));
        return out;
    }

    public static void finish() {
        RunContext.current().finish(config());
    }
}
