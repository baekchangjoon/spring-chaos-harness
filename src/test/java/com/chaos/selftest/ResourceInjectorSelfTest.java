package com.chaos.selftest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.chaos.config.CommandInjectorConfig;
import com.chaos.config.ConfigLoader;
import com.chaos.config.HarnessConfig;
import com.chaos.config.TargetConfig;
import com.chaos.config.Wiring;
import com.chaos.injector.FaultHandle;
import com.chaos.injector.FaultInjector;
import com.chaos.injector.FaultKind;
import com.chaos.injector.FaultSpec;
import com.chaos.injector.Injectors;
import com.chaos.injector.UnsupportedFaultException;
import com.chaos.injector.Verification;
import com.chaos.plan.ScenarioId;
import com.chaos.report.Cell;
import com.chaos.report.RunContext;
import com.chaos.report.Verdict;
import com.chaos.scenario.Load;
import com.chaos.scenario.ResourceBudget;
import com.chaos.scenario.ResourceLimit;
import com.chaos.scenario.ScenarioRunner;
import com.chaos.scenario.ServiceState;
import com.chaos.scenario.StackScenarioEnv;
import com.chaos.support.ChaosStack;
import com.chaos.support.Dependency;
import com.chaos.support.HttpProbe;
import com.chaos.support.ServiceSelfTestTag;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * 자원 주입기 self-test(3단계 설계 5.10·6장, REQ-127·128). selfTest: resource 주입기 × 자원 종류마다 서비스 스택 1개를 띄워
 * 제한 적용 → 주입 → 확인(active) → HTTP 증상(상태 &lt; 500, 사망 없음) → 원복 → 깨끗함 → 제한 원복을 확인한다. 의존성 장애용
 * ServiceInjectorSelfTest 와 분리한 이유: CPU·메모리 종류를 의존성 스펙과 "비-2xx" 단언으로 검사하지 않게 하기 위해서다.
 * REQ-127 은 -Pchaos.config 의 resource 주입기를 열거하고(없으면 0건), REQ-128 은 전용 설정(resource-selftest.yaml)으로 돈다.
 */
@ServiceSelfTestTag
class ResourceInjectorSelfTest {

    static final HarnessConfig CFG = ConfigLoader.loadDefault();
    static final Duration PER_KIND = Duration.ofSeconds(180);
    static final int R1_WORKERS = 4;
    static final int R2_PCT = 85;

    /** 목록이 비었음을 나타내는 자리표시 — 0건 대신 Assumption skip 1건으로 보이게 한다(REQ-134). */
    static final String NONE = "(resource 주입기 없음)";

    static Stream<Arguments> injectorKinds() {
        List<String> names = SelfTestEnumeration.resourceInjectors(CFG);
        if (names.isEmpty()) {
            return Stream.of(Arguments.of(NONE, FaultKind.CPU_SATURATE));
        }
        return names.stream()
                .flatMap(n -> Stream.of(Arguments.of(n, FaultKind.CPU_SATURATE), Arguments.of(n, FaultKind.MEM_PRESSURE)));
    }

    static TargetConfig targetFor(CommandInjectorConfig c) {
        return c.selfTestTarget() != null ? CFG.target(c.selfTestTarget()) : CFG.publicTargets().get(0);
    }

    @ParameterizedTest(name = "[{0}] {1}")
    @MethodSource("injectorKinds")
    @DisplayName("REQ-127: SERVICE 주입기 × 종류가 기대표대로 동작하고 스택 종료 뒤 보조 컨테이너가 남지 않는다")
    void injectorKindOnServiceStack(String name, FaultKind kind) {
        Assumptions.assumeFalse(NONE.equals(name), "-Pchaos.config 설정에 selfTest: resource 주입기가 없다");
        CommandInjectorConfig c = (CommandInjectorConfig) CFG.injectors().get(name);
        TargetConfig target = targetFor(c);
        FaultInjector inj = Injectors.create(name, CFG);
        if (!inj.supported(Dependency.SERVICE).contains(kind)) {
            // N/S 종류는 self-test 대상이 아니다 — 미지원 예외만 확인한다
            assertThatThrownBy(() -> inj.inject(spec(kind, 488))).isInstanceOf(UnsupportedFaultException.class);
            return;
        }
        String stackId;
        String serviceId;
        try (ChaosStack stack = ChaosStack.forTarget(target, Map.of(Dependency.DB, Wiring.DIRECT), inj)) {
            stack.start();
            stackId = stack.stackId();
            serviceId = stack.context().containerId("service");
            assertThat(inj.prepareFailure()).as("prepare 실패").isEmpty();
            StackScenarioEnv env = new StackScenarioEnv(stack);
            assertTimeoutPreemptively(PER_KIND, () -> exercise(name, kind, inj, env, target.stimulus(), serviceId),
                    "[" + name + "] " + kind + " 가 " + PER_KIND.toSeconds() + "s 안에 끝나지 않았다");
        }
        assertThat(ServiceInjectorSelfTest.helperCount(stackId)).as("스택 종료 후 chaos.stack=" + stackId + " 잔존").isZero();
        assertThat(ResourceSelfTestSupport.stressHelpers(serviceId)).as("스택 종료 후 stress 보조 컨테이너 잔존").isZero();
    }

    private static void exercise(String name, FaultKind kind, FaultInjector inj, StackScenarioEnv env, String path,
                                 String serviceId) {
        String what = "[" + name + "] " + kind;
        HttpProbe.Result base = env.probe(path, 15);
        assertThat(base.isHttpStatus()).as(what + " baseline " + base).isTrue();
        ResourceLimit limit = kind == FaultKind.CPU_SATURATE ? ResourceLimit.CPU_1CORE : ResourceLimit.MEM_1024;
        ServiceState start = env.serviceState();
        env.applyLimit(limit);
        boolean restored;
        Verification vc;
        FaultHandle h = null;
        Throwable primary = null;
        try {
            h = inj.inject(spec(kind, kind == FaultKind.MEM_PRESSURE ? u0(env, what) : 0));
            assertThat(h.verifyActive()).as(what + " verifyActive").isEqualTo(Verification.ACTIVE);
            HttpProbe.Result r = env.probe(path, 15);
            assertThat(r.responded() && r.status() < 500).as(what + " HTTP 상태 < 500: " + r).isTrue();
            assertThat(env.serviceState().diedSince(start)).as(what + " 컨테이너 사망").isFalse();
        } catch (Throwable t) {
            primary = t;
            throw t;
        } finally {
            // ScenarioRunner.cleanupResource 처럼 각 단계를 따로 감싼다 — recover 가 실패해도 verifyClean·제한 원복은 돈다
            List<Throwable> cleanup = new ArrayList<>();
            if (h != null) {
                try {
                    h.close();
                } catch (RuntimeException e) {
                    cleanup.add(new AssertionError(what + " recover 실패: " + e.getMessage(), e));
                }
            }
            // 제한을 유지한 채 깨끗함을 본다(설계 5.3 10단계)
            try {
                vc = inj.verifyClean(Dependency.SERVICE);
            } catch (RuntimeException e) {
                vc = null;
                cleanup.add(new AssertionError(what + " verifyClean 오류: " + e.getMessage(), e));
            }
            try {
                restored = env.restoreLimit(limit);
            } catch (RuntimeException e) {
                restored = false;
                cleanup.add(new AssertionError(what + " 제한 원복 오류: " + e.getMessage(), e));
            }
            if (primary != null) {
                // 원래 실패를 주 예외로 남기고 원복 쪽 실패는 suppressed 로 붙인다
                if (!restored) {
                    cleanup.add(new AssertionError(what + " 제한 원복 실패"));
                }
                cleanup.forEach(primary::addSuppressed);
            } else if (!cleanup.isEmpty()) {
                AssertionError err = new AssertionError(what + " 원복 단계 실패");
                cleanup.forEach(err::addSuppressed);
                throw err;
            }
        }
        assertThat(vc).as(what + " verifyClean").isEqualTo(Verification.INACTIVE);
        assertThat(restored).as(what + " 제한 원복").isTrue();
        assertThat(ResourceSelfTestSupport.inspect(serviceId, "{{.State.Running}}")).as(what + " running").isEqualTo("true");
        assertThat(env.awaitBaseline(path, base.status(), 30)).as(what + " baseline 복귀").isTrue();
    }

    /** 제한 하 무부하 사용량 U0(MiB). docker stats 가 시작 직후 비면 3회까지 다시 읽는다. */
    private static long u0(StackScenarioEnv env, String what) {
        for (int i = 0; i < 3; i++) {
            Optional<Load> l = env.observeLoad();
            if (l.isPresent()) {
                return l.get().memMb();
            }
        }
        throw new AssertionError(what + " U0 관측 불가");
    }

    /** R1·R2 와 같은 강도의 스펙(워커 4, 메모리는 U0 로 계산한 점유량). */
    static FaultSpec spec(FaultKind kind, long u0Mb) {
        if (kind == FaultKind.CPU_SATURATE) {
            return FaultSpec.cpuSaturate(R1_WORKERS);
        }
        ResourceBudget b = ResourceBudget.of(u0Mb)
                .orElseThrow(() -> new AssertionError("제한 하 여유 부족: U0 " + u0Mb + "MB"));
        return FaultSpec.memPressure(b.bytes(), R2_PCT, b.activeMb(), b.cleanMb());
    }

    @Test
    @DisplayName("REQ-128: 부하를 만들지 않는 SERVICE 주입기의 R1 시도는 INVALID(verifyActive=INACTIVE)다")
    void noOpInjectorIsInvalid(@TempDir Path dir) {
        HarnessConfig res = ResourceSelfTestSupport.resourceConfig();
        FaultInjector inj = Injectors.create("noop", res);
        RunContext ctx = ResourceSelfTestSupport.context(dir, ChaosStack.RUN_ID + "-noop");
        List<Cell> cells;
        try (ChaosStack stack = ChaosStack.forTarget(res.target("petclinic"), Map.of(Dependency.DB, Wiring.DIRECT), inj)) {
            stack.start();
            cells = ScenarioRunner.run(ResourceSelfTestSupport.unit(res, "noop", ScenarioId.R1), new StackScenarioEnv(stack),
                    ctx, false, res.defaults().probeTimeoutSeconds());
        }
        assertThat(cells).singleElement().satisfies(c -> {
            assertThat(c.verdict()).isEqualTo(Verdict.INVALID);
            assertThat(c.evidence()).isEqualTo("INVALID(주입 실패: verifyActive=INACTIVE)");
        });
    }
}
