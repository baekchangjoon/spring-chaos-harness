package com.chaos.selftest;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.HarnessConfig;
import com.chaos.config.Wiring;
import com.chaos.injector.FaultInjector;
import com.chaos.injector.Injectors;
import com.chaos.plan.RunPlanner;
import com.chaos.plan.RunUnit;
import com.chaos.plan.ScenarioId;
import com.chaos.report.Attempt;
import com.chaos.report.Cell;
import com.chaos.report.ReportVerifier;
import com.chaos.report.RunContext;
import com.chaos.report.Verdict;
import com.chaos.scenario.ScenarioRunner;
import com.chaos.scenario.StackScenarioEnv;
import com.chaos.support.ChaosStack;
import com.chaos.support.Dependency;
import com.chaos.support.ServiceSelfTestTag;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 자원 시도의 제한 원복 self-test(3단계 설계 5.3·6장, REQ-129·130). 전용 설정(resource-selftest.yaml)의 가짜 주입기로
 * 주입 실패·verify 예외·사망(PID 1 SIGKILL) 경로를 실제 petclinic 스택에서 만들고, 시도가 끝난 뒤 CPU 쿼터 −1·메모리 2GiB·
 * running 을 확인한다. -Pchaos.config 와 무관하게 돈다(대상 이미지 chaos-petclinic:local 이 필요하다).
 */
@ServiceSelfTestTag
class ResourceLimitRestoreSelfTest {

    @ParameterizedTest(name = "[{0}] → {1}")
    @CsvSource({
        "failing, INVALID(주입 실패:",
        "verify-error, INVALID(주입 후 오류:",
        "killer, 컨테이너 사망("
    })
    @DisplayName("REQ-129: 주입 실패·verify 예외·사망 경로 뒤에도 CPU 쿼터 −1, 메모리 2GiB, 컨테이너 running 이다")
    void limitsRestoredOnFailurePaths(String injector, String evidencePrefix, @TempDir Path dir) {
        HarnessConfig res = ResourceSelfTestSupport.resourceConfig();
        FaultInjector inj = Injectors.create(injector, res);
        RunContext ctx = ResourceSelfTestSupport.context(dir, ChaosStack.RUN_ID + "-" + injector);
        int probeSec = res.defaults().probeTimeoutSeconds();
        try (ChaosStack stack = ChaosStack.forTarget(res.target("petclinic"), Map.of(Dependency.DB, Wiring.DIRECT), inj)) {
            stack.start();
            String id = stack.context().containerId("service");
            StackScenarioEnv env = new StackScenarioEnv(stack);

            List<Cell> r1 = ScenarioRunner.run(ResourceSelfTestSupport.unit(res, injector, ScenarioId.R1), env, ctx, false, probeSec);
            assertThat(r1).singleElement().satisfies(c -> assertThat(c.evidence()).as("R1 증거").startsWith(evidencePrefix));
            assertThat(ResourceSelfTestSupport.inspect(id, "{{.HostConfig.CpuQuota}}")).as("R1 뒤 CPU 쿼터").isEqualTo("-1");
            assertThat(ResourceSelfTestSupport.inspect(id, "{{.State.Running}}")).as("R1 뒤 running").isEqualTo("true");

            List<Cell> r2 = ScenarioRunner.run(ResourceSelfTestSupport.unit(res, injector, ScenarioId.R2), env, ctx, false, probeSec);
            assertThat(r2).singleElement().satisfies(c -> assertThat(c.evidence()).as("R2 증거").startsWith(evidencePrefix));
            assertThat(ResourceSelfTestSupport.inspect(id, "{{.HostConfig.Memory}}")).as("R2 뒤 메모리")
                    .isEqualTo(String.valueOf(ResourceSelfTestSupport.RELAXED_MEMORY_BYTES));
            assertThat(ResourceSelfTestSupport.inspect(id, "{{.HostConfig.CpuQuota}}")).as("R2 뒤 CPU 쿼터").isEqualTo("-1");
            assertThat(ResourceSelfTestSupport.inspect(id, "{{.State.Running}}")).as("R2 뒤 running").isEqualTo("true");
            assertThat(env.discarded()).as("원복 성공이면 스택을 버리지 않는다").isFalse();
        }
    }

    @Test
    @DisplayName("REQ-130: PID 1 을 죽이는 R2 × 3회는 시도 3개가 모두 RED, INVALID 0, 전용 실행 디렉터리의 verify 위반 0 이다")
    void deathAttemptsAreRedAndRunVerifies(@TempDir Path dir) {
        HarnessConfig cfg = ResourceSelfTestSupport.withCellStore(ResourceSelfTestSupport.resourceConfig(),
                dir.resolve("resource-cells.json"));
        List<RunUnit> units = RunPlanner.plan(cfg);
        assertThat(units).as("resource-selftest.yaml runs = killer × R2").hasSize(1);
        RunUnit unit = units.get(0);
        assertThat(unit.repeatOf(ScenarioId.R2)).isEqualTo(3);
        FaultInjector inj = Injectors.create(unit.injector(), cfg);
        RunContext ctx = ResourceSelfTestSupport.context(dir, ChaosStack.RUN_ID + "-death");
        try (ChaosStack stack = ChaosStack.forTarget(unit.target(), Map.of(Dependency.DB, Wiring.DIRECT), inj)) {
            stack.start();
            ScenarioRunner.run(unit, new StackScenarioEnv(stack), ctx, cfg.report().isCompare(),
                    cfg.defaults().probeTimeoutSeconds()).forEach(ctx::add);
        }
        ctx.finish(cfg);

        assertThat(ctx.cells()).singleElement().satisfies(c -> {
            assertThat(c.verdict()).isEqualTo(Verdict.RED);
            assertThat(c.attempts()).hasSize(3).extracting(Attempt::verdict).containsOnly(Verdict.RED);
        });
        assertThat(ctx.cells()).noneMatch(c -> c.verdict() == Verdict.INVALID);
        assertThat(ReportVerifier.verify(ctx.dir(), cfg)).as("verify 위반").isEmpty();
    }
}
