package com.chaos;

import static com.chaos.support.HttpProbe.probe;

import com.chaos.scenario.DependencyScenarios;
import com.chaos.support.ChaosScenario;
import com.chaos.support.ChaosStack;
import com.chaos.support.ChaosTarget;
import com.chaos.support.Dependency;
import com.chaos.support.GapReport;
import com.chaos.support.HttpProbe;
import com.chaos.support.Targets;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Redis 장애 시나리오 — Redis 의존 서비스만 대상(auth-user, mindgraph).
 *
 * <p>Redis 는 캐시·세션 용도라 장애 시 <b>DB 로 폴백해 느려질 뿐</b>이어야 이상적이다.
 * 이 시나리오는 캐시 장애가 요청 경로를 막는지(hang·5xx)를 드러낸다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RedisFaultScenarioTest {

    static List<ChaosTarget> targets() {
        return Targets.ALL.stream().filter(ChaosTarget::needsRedis).toList();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("targets")
    @ChaosScenario
    void scenarios(ChaosTarget t) {
        try (ChaosStack stack = ChaosStack.forTarget(t)) {
            stack.start();
            HttpProbe.Result baseline = probe(stack.baseUri(), t.dbEndpoint(), 10);
            Assumptions.assumeTrue(baseline.responded(), t.name() + " baseline 확립 실패");

            DependencyScenarios.runNetworkScenarios(stack, t, Dependency.REDIS, "REDIS", baseline);
        }
        GapReport.flush();
    }

    @AfterAll
    void writeReport() {
        GapReport.write(Path.of("docs/resilience-gap-report.md"));
    }
}
