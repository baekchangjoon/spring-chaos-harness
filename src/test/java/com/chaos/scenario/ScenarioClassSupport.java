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
    public static void execute(RunUnit unit, BiFunction<ChaosStack, StackScenarioEnv, List<Cell>> body) {
        RunContext ctx = RunContext.current();
        FaultInjector injector = unit.domain().viaSpi() ? Injectors.create(unit.injector(), config()) : null;
        Map<Dependency, Wiring> wiring = unit.domain().viaSpi() && unit.wiring() != Wiring.NA
                ? Map.of(unit.domain().dependency(), unit.wiring()) : Map.of();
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
            body.apply(stack, env).forEach(ctx::add);
        }
    }

    /** SPI 단위의 기본 실행(ScenarioRunner). */
    public static void runSpi(RunUnit unit) {
        execute(unit, (stack, env) -> ScenarioRunner.run(unit, env, RunContext.current()));
    }

    public static void finish() {
        RunContext.current().finish(config());
    }
}
