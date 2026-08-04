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
 * Kafka 장애 시나리오 — Kafka 의존 서비스만 대상.
 *
 * <p>Kafka 는 대개 비동기 경로라 HTTP 응답에 직접 영향이 없어야 "정상"이다. 이 시나리오가
 * 드러내려는 것은 <b>브로커 장애가 동기 요청 경로로 새는지</b>(hang·5xx 전파)와
 * 복구 후 정상 복귀 여부다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class KafkaFaultScenarioTest {

    static List<ChaosTarget> targets() {
        return Targets.ALL.stream().filter(ChaosTarget::needsKafka).toList();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("targets")
    @ChaosScenario
    void scenarios(ChaosTarget t) {
        try (ChaosStack stack = ChaosStack.forTarget(t)) {
            stack.start();
            HttpProbe.Result baseline = probe(stack.baseUri(), t.dbEndpoint(), 10);
            Assumptions.assumeTrue(baseline.responded(), t.name() + " baseline 확립 실패");

            DependencyScenarios.runNetworkScenarios(stack, t, Dependency.KAFKA, "KAFKA", baseline);
        }
        GapReport.flush();
    }

    @AfterAll
    void writeReport() {
        GapReport.write(Path.of("docs/resilience-gap-report.md"));
    }
}
