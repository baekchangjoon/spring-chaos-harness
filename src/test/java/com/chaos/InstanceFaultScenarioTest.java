package com.chaos;

import static org.assertj.core.api.Assertions.assertThat;

import static com.chaos.support.HttpProbe.awaitBaseline;
import static com.chaos.support.HttpProbe.probe;

import com.chaos.config.Domain;
import com.chaos.plan.RunUnit;
import com.chaos.plan.ScenarioId;
import com.chaos.report.Cell;
import com.chaos.report.RunContext;
import com.chaos.report.Verdict;
import com.chaos.scenario.ScenarioClassSupport;
import com.chaos.scenario.ScenarioRunner;
import com.chaos.scenario.StackScenarioEnv;
import com.chaos.support.ChaosScenario;
import com.chaos.support.ChaosStack;
import com.chaos.support.HttpProbe;
import com.chaos.support.InstanceFaults;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * 인스턴스 장애 시나리오 — EC2 인스턴스 장애를 <b>컨테이너 레벨로 근사</b>한다(SPI 밖, 셀 injector=docker-api).
 *
 * <p>한계: 프로세스 프리즈·급사·재기동·자원 압박은 재현하지만 AZ 단절이나 EBS 성능 저하는 재현하지 못한다.
 */
class InstanceFaultScenarioTest {

    static List<RunUnit> units() {
        return ScenarioClassSupport.units(Domain.INSTANCE);
    }

    @ParameterizedTest(name = "{0}", allowZeroInvocations = true)
    @MethodSource("units")
    @ChaosScenario
    void scenarios(RunUnit unit) {
        assertThat(ScenarioClassSupport.execute(unit, (stack, env) -> run(unit, stack, env)))
                .isEqualTo(unit.scenarios().size());
    }

    private static List<Cell> run(RunUnit unit, ChaosStack stack, StackScenarioEnv env) {
        RunContext ctx = RunContext.current();
        List<Cell> out = new ArrayList<>();
        String img = env.imageId();
        String rev = env.sourceRev();
        String ep = unit.target().stimulus();
        String base = stack.baseUri();
        InstanceFaults instance = stack.instanceFaults();

        HttpProbe.Result baseline = probe(base, ep, 10);
        if (!baseline.responded()) {
            for (ScenarioId s : unit.scenarios()) {
                out.add(ScenarioRunner.cell(unit, s, Verdict.INVALID, false, false, "INVALID(baseline 실패)", img, rev, ctx));
            }
            return out;
        }
        for (ScenarioId s : unit.scenarios()) {
            try {
                Cell c = measure(unit, s, stack, instance, ep, baseline, img, rev, ctx);
                out.add(c);
                if (!c.minMet()) {
                    // 복구되지 않은 컨테이너에서 다음 시나리오를 돌리지 않는다(ScenarioRunner 와 같은 규칙)
                    return ScenarioClassSupport.fillMissing(unit, out, "baseline 미복귀", ctx);
                }
            } catch (RuntimeException e) {
                // 측정한 셀은 유지하고, 컨테이너 상태를 알 수 없으므로 나머지는 INVALID 로 남긴다
                return ScenarioClassSupport.fillMissing(unit, out,
                        s.id() + " 실행 오류: " + e.getClass().getSimpleName(), ctx);
            }
        }
        return out;
    }

    private static Cell measure(RunUnit unit, ScenarioId s, ChaosStack stack, InstanceFaults instance, String ep,
                                HttpProbe.Result baseline, String img, String rev, RunContext ctx) {
            return switch (s) {
                case I1 -> {
                    // 프로세스 프리즈 — 무응답이 정상 관측, 해제 후 복귀해야 한다.
                    instance.freeze();
                    HttpProbe.Result frozen;
                    try {
                        frozen = probe(stack.baseUri(), ep, 10);
                    } finally {
                        instance.unfreeze();
                    }
                    boolean ok = awaitBaseline(stack.baseUri(), ep, baseline.status(), 60);
                    yield judged(unit, s, ok, ok && !frozen.responded(),
                            "프리즈 중 " + (frozen.responded() ? "status=" + frozen.status() : "무응답")
                                    + ", 해제 후 " + (ok ? "60s 내 복귀" : "복귀 실패"), img, rev, ctx);
                }
                case I2 -> {
                    // 급사 후 재기동 — 재시작하면 호스트 포트가 바뀌므로 base URI 를 다시 읽는다.
                    instance.kill();
                    long t0 = System.nanoTime();
                    instance.restart();
                    boolean ok = awaitBaseline(stack.baseUri(), ep, baseline.status(), 120);
                    long ms = (System.nanoTime() - t0) / 1_000_000;
                    yield judged(unit, s, ok, ok && ms < 60_000,
                            ok ? "재기동 후 " + ms + "ms 만에 복귀" : "120s 내 복귀 실패", img, rev, ctx);
                }
                case I3 -> {
                    // CPU 압박 — 5% 코어에서도 유한 시간 내 응답(느려지되 죽지 않음).
                    instance.throttleCpu(5);
                    HttpProbe.Result t;
                    try {
                        t = probe(stack.baseUri(), ep, 30);
                    } finally {
                        instance.restoreCpu();
                    }
                    boolean back = awaitBaseline(stack.baseUri(), ep, baseline.status(), 60);
                    yield judged(unit, s, t.responded() && back, t.responded() && t.ms() < 10_000 && back,
                            "5%코어에서 " + (t.responded() ? "status=" + t.status() + " (" + t.ms() + "ms)" : "무응답")
                                    + ", 해제 후 " + (back ? "복귀" : "복귀 실패"), img, rev, ctx);
                }
                case I4 -> {
                    // 메모리 압박 — OOM 이 나더라도 재기동으로 복구되어야 한다.
                    instance.limitMemory(96);
                    boolean oom;
                    try {
                        probe(stack.baseUri(), ep, 20);
                        oom = instance.wasOomKilled();
                    } finally {
                        instance.restoreMemory();
                        if (!instance.isRunning()) {
                            instance.restart();
                        }
                    }
                    boolean ok = awaitBaseline(stack.baseUri(), ep, baseline.status(), 120);
                    yield judged(unit, s, ok, ok && !oom,
                            (oom ? "OOM-kill 발생" : "OOM 없이 견딤") + ", 이후 " + (ok ? "정상 복귀" : "120s 내 복귀 실패"),
                            img, rev, ctx);
                }
                default -> throw new IllegalStateException("INSTANCE 시나리오가 아님: " + s);
            };
    }

    private static Cell judged(RunUnit u, ScenarioId s, boolean min, boolean ideal, String ev, String img, String rev,
                               RunContext ctx) {
        return ScenarioRunner.cell(u, s, min ? Verdict.PASS : Verdict.RED, min, ideal, ev, img, rev, ctx);
    }

    @AfterAll
    static void finish() {
        ScenarioClassSupport.finish();
    }
}
