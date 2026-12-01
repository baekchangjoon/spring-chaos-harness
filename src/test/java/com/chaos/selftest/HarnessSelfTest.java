package com.chaos.selftest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.chaos.config.ConfigLoader;
import com.chaos.config.HarnessConfig;
import com.chaos.injector.FaultHandle;
import com.chaos.injector.FaultInjector;
import com.chaos.injector.FaultKind;
import com.chaos.injector.FaultSpec;
import com.chaos.injector.Injectors;
import com.chaos.injector.UnsupportedFaultException;
import com.chaos.injector.Verification;
import com.chaos.report.Journal;
import com.chaos.report.RunContext;
import com.chaos.support.ChaosStack;
import com.chaos.support.DbKind;
import com.chaos.support.Dependency;
import com.chaos.support.HarnessSelfTestTag;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * 하니스 자체 정확성 — 설정의 모든 주입기가 장애를 실제로 주입·원복하는지(REQ-024/025/026/054).
 * 서비스 없는 infraOnly 스택(엔진별 1개, 클래스 수명)을 공유하고 주입기만 바꾼다(계획 개정 1 G-I5).
 */
@HarnessSelfTestTag
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HarnessSelfTest {

    private static final HarnessConfig CFG = ConfigLoader.loadDefault();

    private final Map<DbKind, ChaosStack> stacks = new EnumMap<>(DbKind.class);
    private final Map<String, FaultInjector> injectors = new HashMap<>();

    /** 판정 결과: 성공 여부·소요·오류 종류. 재현성은 (ok, errorKind) 로 비교한다. */
    record Symptom(boolean ok, long ms, String errorKind) {
        String shape() {
            return ok ? "OK" : errorKind;
        }
    }

    static Stream<Arguments> supportedCases() {
        List<Arguments> out = new ArrayList<>();
        for (String name : SelfTestEnumeration.infraInjectors(CFG)) {
            ConfigLoader.validateForInfraOnly(name, CFG.injectors().get(name));
            FaultInjector probe = Injectors.create(name, CFG);
            for (DbKind engine : DbKind.values()) {
                for (FaultKind k : probe.supported(Dependency.DB)) {
                    out.add(Arguments.of(engine, name, k));
                }
            }
        }
        return out.stream();
    }

    static Stream<Arguments> unsupportedCases() {
        List<Arguments> out = new ArrayList<>();
        for (String name : SelfTestEnumeration.infraInjectors(CFG)) {
            FaultInjector probe = Injectors.create(name, CFG);
            for (FaultKind k : FaultKind.values()) {
                if (!probe.supported(Dependency.DB).contains(k)) {
                    out.add(Arguments.of(name, k));
                }
            }
        }
        return out.stream();
    }

    private ChaosStack stack(DbKind engine) {
        return stacks.computeIfAbsent(engine, e -> {
            ChaosStack s = ChaosStack.infraOnly(e, null);
            try {
                s.start();
            } catch (RuntimeException ex) {
                // 맵에 들어가지 않으면 closeAll 이 닫지 못하므로 여기서 정리한다
                try {
                    s.close();
                } catch (RuntimeException c) {
                    ex.addSuppressed(c);
                }
                throw ex;
            }
            return s;
        });
    }

    private FaultInjector injector(DbKind engine, String name) {
        return injectors.computeIfAbsent(engine + "/" + name, k -> {
            FaultInjector inj = Injectors.create(name, CFG);
            inj.onStackStarted(stack(engine).context());
            return inj;
        });
    }

    private static FaultSpec spec(FaultKind k) {
        return switch (k) {
            case DOWN_REFUSE -> FaultSpec.down(Dependency.DB);
            case DOWN_BLACKHOLE -> FaultSpec.blackhole(Dependency.DB);
            case LATENCY -> FaultSpec.latency(Dependency.DB, 1500);
            case RESET -> FaultSpec.reset(Dependency.DB);
            case TIMEOUT -> FaultSpec.timeout(Dependency.DB, 1000);
            case BANDWIDTH -> FaultSpec.bandwidth(Dependency.DB, 50);
            case CALL_ERROR -> FaultSpec.callError(Dependency.DB);
            // 자원 장애는 SERVICE 대상이다(3단계). 의존성 self-test 에서는 미지원 경로로만 쓰인다
            case CPU_SATURATE -> FaultSpec.cpuSaturate(4);
            case MEM_PRESSURE -> FaultSpec.memPressure(335544320L, 85, 683, 587);
        };
    }

    private static Symptom probe(ChaosStack stack, String sql) {
        long t0 = System.nanoTime();
        try (Connection c = stack.probeConnection(); var rs = c.createStatement().executeQuery(sql)) {
            rs.next();
            rs.getString(1);
            return new Symptom(true, elapsed(t0), null);
        } catch (Exception e) {
            return new Symptom(false, elapsed(t0), e.getClass().getSimpleName());
        }
    }

    private static long elapsed(long t0) {
        return (System.nanoTime() - t0) / 1_000_000;
    }

    private static String query(FaultKind k) {
        return k == FaultKind.BANDWIDTH ? "SELECT repeat('x', 200000)" : "SELECT '1'";
    }

    private void awaitOk(ChaosStack stack) {
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(300))
                .until(() -> probe(stack, "SELECT '1'").ok());
    }

    /** REQ-024 판정식 표. */
    private static void assertSymptom(FaultKind k, Symptom s, long baseMs) {
        switch (k) {
            case DOWN_REFUSE -> assertThat(s.ok() || s.ms() >= 1000).as("1초 미만 예외: " + s).isFalse();
            case DOWN_BLACKHOLE -> {
                assertThat(s.ok()).as("블랙홀은 타임아웃 예외: " + s).isFalse();
                assertThat(s.ms()).as("소켓 타임아웃 3초 근방: " + s).isBetween(2000L, 5000L);
            }
            case TIMEOUT -> {
                assertThat(s.ok()).as("연결 종료 예외: " + s).isFalse();
                assertThat(s.ms()).as(s.toString()).isBetween(1000L, 4000L);
            }
            case LATENCY -> {
                assertThat(s.ok()).as("지연은 성공: " + s).isTrue();
                assertThat(s.ms()).as(s.toString()).isGreaterThanOrEqualTo(1000L);
            }
            case RESET -> assertThat(s.ok() || s.ms() >= 3000).as("3초 미만 예외: " + s).isFalse();
            case BANDWIDTH -> assertThat(s.ms()).as("기준 " + baseMs + "ms + 1000ms 초과: " + s)
                    .isGreaterThan(baseMs + 1000);
        }
    }

    @ParameterizedTest(name = "{0} × {1} × {2}")
    @MethodSource("supportedCases")
    @DisplayName("REQ-024/025: 주입기가 장애를 기대 증상대로 주입하고 원복하며 2회 재현된다")
    void faultSymptoms(DbKind engine, String injectorName, FaultKind kind) {
        ChaosStack stack = stack(engine);
        FaultInjector inj = injector(engine, injectorName);
        awaitOk(stack);
        long baseMs = probe(stack, query(kind)).ms();
        List<String> shapes = new ArrayList<>();
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            for (int i = 0; i < 2; i++) {
                long t0 = System.nanoTime();
                FaultHandle h = inj.inject(spec(kind));
                long injectMs = elapsed(t0);
                Symptom s;
                Verification va;
                long r0;
                try {
                    va = h.verifyActive();
                    assertThat(va).as("주입 직후 활성").isEqualTo(Verification.ACTIVE);
                    s = probe(stack, query(kind));
                } finally {
                    r0 = System.nanoTime();
                    h.close();
                }
                RunContext ctx = RunContext.current();
                ctx.journal().append(new Journal.JournalEntry(ctx.runId(), ctx.harnessSha(), injectorName,
                        "infraOnly-" + engine, "selftest", kind, injectMs, elapsed(r0), va,
                        inj.verifyClean(Dependency.DB), s.ok() ? null : s.errorKind(), "selftest"));
                assertSymptom(kind, s, baseMs);
                shapes.add(s.shape());
                assertThat(inj.verifyClean(Dependency.DB)).as("원복 확인").isEqualTo(Verification.INACTIVE);
                awaitOk(stack);
            }
        });
        assertThat(shapes.get(1)).as("2회 재현").isEqualTo(shapes.get(0));
    }

    @ParameterizedTest(name = "{0} × {1}")
    @MethodSource("unsupportedCases")
    @DisplayName("REQ-026: 미지원 장애는 UnsupportedFaultException 이고 상태가 바뀌지 않는다")
    void unsupportedFaultThrows(String injectorName, FaultKind kind) {
        ChaosStack stack = stack(DbKind.POSTGRES);
        FaultInjector inj = injector(DbKind.POSTGRES, injectorName);
        FaultSpec unsupported = spec(kind);
        assertThatThrownBy(() -> inj.inject(unsupported)).isInstanceOf(UnsupportedFaultException.class);
        assertThat(inj.verifyClean(Dependency.DB)).isEqualTo(Verification.INACTIVE);
        assertThat(probe(stack, "SELECT '1'").ok()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(DbKind.class)
    @DisplayName("REQ-054: 프로브 커넥션에 엔진별 단위의 connect/socket 타임아웃이 설정된다")
    void probeTimeoutsConfigured(DbKind engine) throws Exception {
        try (Connection c = stack(engine).probeConnection()) {
            String url = c.getMetaData().getURL();
            if (engine == DbKind.MYSQL) {
                assertThat(url).contains("connectTimeout=3000").contains("socketTimeout=3000");
            } else {
                assertThat(url).contains("connectTimeout=3").contains("socketTimeout=3").doesNotContain("3000");
            }
        }
    }

    @AfterAll
    void closeAll() {
        RuntimeException failures = null;
        for (AutoCloseable c : java.util.stream.Stream.concat(injectors.values().stream(), stacks.values().stream()).toList()) {
            try {
                c.close();
            } catch (Exception e) {
                if (failures == null) {
                    failures = new IllegalStateException("self-test 스택 정리 중 오류");
                }
                failures.addSuppressed(e);
            }
        }
        if (failures != null) {
            throw failures;
        }
    }
}
