package com.chaos;

import static com.chaos.support.HttpProbe.probe;

import com.chaos.support.ChaosScenario;
import com.chaos.support.ChaosStack;
import com.chaos.support.ChaosTarget;
import com.chaos.support.Dependency;
import com.chaos.support.GapReport;
import com.chaos.support.HttpProbe;
import com.chaos.support.Targets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Kafka <b>이벤트 체인</b> 시나리오 — "발행 → 소비 → 결과 조회"를 실제로 태워서 브로커 장애가
 * 소비 파이프라인에 미치는 영향을 관측한다.
 *
 * <p>앞선 {@code KafkaFaultScenarioTest} 는 HTTP 읽기 경로만 봤기 때문에 "브로커가 죽어도
 * HTTP 는 멀쩡"이라는 자명한 결과만 나왔다. 여기서는 analytics 가 {@code diary.created} 를
 * 소비해 DB 에 적재하고 {@code /internal/analytics/global} 의 totalPoints 가 증가하는 경로를
 * 사용하므로, 다음 질문에 답할 수 있다:
 *
 * <ul>
 *   <li>K1 — 정상일 때 발행한 이벤트가 실제로 소비·반영되는가(파이프라인 살아있음 확인)</li>
 *   <li>K2 — 브로커 링크 장애 중 발행한 이벤트가 <b>복구 후 따라잡히는가</b>(유실 vs 재개)</li>
 * </ul>
 *
 * <p>테스트는 호스트 리스너로 발행하므로(프록시 미경유) 서비스 링크가 끊긴 동안에도 발행이 가능하다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class KafkaChainScenarioTest {

    private static final ChaosTarget TARGET = Targets.ANALYTICS;
    private static final String TOPIC = "diary.created";
    private static final String GLOBAL = "/internal/analytics/global";

    @Test
    @ChaosScenario
    @DisplayName("analytics: diary.created 소비 체인")
    void consumptionChain() throws Exception {
        try (ChaosStack stack = ChaosStack.forTarget(TARGET)) {
            stack.start();
            String base = stack.baseUri();

            HttpProbe.Result baseline = probe(base, GLOBAL, 10);
            Assumptions.assumeTrue(baseline.responded() && baseline.status() == 200,
                    "analytics baseline 확립 실패");
            long start = totalPoints(base);

            // K1: 정상 브로커 — 발행한 이벤트가 소비되어 집계에 반영되는가
            publish(stack, event());
            boolean consumed = awaitTotalPoints(base, start + 1, 60);
            GapReport.add(new GapReport.Cell(TARGET.name(), "KAFKA", "K1 consume-chain",
                    consumed, consumed,
                    consumed ? "발행 1건이 60s 내 집계 반영(totalPoints " + start + "→" + (start + 1) + ")"
                            : "60s 내 미반영(totalPoints=" + totalPoints(base) + ")"));
            Assumptions.assumeTrue(consumed, "소비 체인이 정상 동작하지 않아 K2 판정 불가");

            // K2: 브로커 링크 장애 중 발행 → 복구 후 따라잡는가(유실 여부)
            long before = totalPoints(base);
            stack.faults(Dependency.KAFKA).down();
            publish(stack, event()); // 호스트 리스너로 발행(서비스 링크만 끊긴 상태)
            boolean consumedWhileDown = awaitTotalPoints(base, before + 1, 15);

            stack.faults(Dependency.KAFKA).recover();
            boolean caughtUp = awaitTotalPoints(base, before + 1, 90);
            GapReport.add(new GapReport.Cell(TARGET.name(), "KAFKA", "K2 catch-up-after-outage",
                    caughtUp, caughtUp && !consumedWhileDown,
                    caughtUp ? "장애 중 발행분을 복구 후 90s 내 따라잡음"
                            : "복구 후 90s 내 미반영 — 이벤트 유실 가능(totalPoints=" + totalPoints(base) + ")"));
        }
    }

    @AfterAll
    void writeReport() {
        GapReport.write(Path.of("docs/resilience-gap-report.md"));
    }

    // --- helpers ---

    private static String event() {
        String id = UUID.randomUUID().toString();
        return """
                {"eventId":"%s","userId":"chaos-user","diaryId":"%s",
                 "primaryEmotion":"JOY","energyScore":7,"occurredAt":"%s"}
                """.formatted(id, id, Instant.now().toString());
    }

    private static void publish(ChaosStack stack, String payload) throws Exception {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, stack.kafkaBootstrapForHost());
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 30000);
        props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 15000);
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
            producer.send(new ProducerRecord<>(TOPIC, payload)).get();
        }
    }

    /** {@code /internal/analytics/global} 의 totalPoints 값. 조회 실패 시 -1. */
    private static long totalPoints(String base) {
        HttpProbe.Result r = probe(base, GLOBAL, 10);
        if (!r.isHttpStatus() || r.status() != 200) {
            return -1;
        }
        return readTotalPoints(base);
    }

    private static long readTotalPoints(String base) {
        try {
            var client = java.net.http.HttpClient.newHttpClient();
            var req = java.net.http.HttpRequest.newBuilder(java.net.URI.create(base + GLOBAL))
                    .timeout(Duration.ofSeconds(10)).GET().build();
            String body = client.send(req, java.net.http.HttpResponse.BodyHandlers.ofString()).body();
            var m = java.util.regex.Pattern.compile("\"totalPoints\"\\s*:\\s*(\\d+)").matcher(body);
            return m.find() ? Long.parseLong(m.group(1)) : -1;
        } catch (Exception e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    private static boolean awaitTotalPoints(String base, long expectedAtLeast, int maxSec) {
        try {
            org.awaitility.Awaitility.await()
                    .atMost(Duration.ofSeconds(maxSec))
                    .pollInterval(Duration.ofSeconds(2))
                    .until(() -> totalPoints(base) >= expectedAtLeast);
            return true;
        } catch (org.awaitility.core.ConditionTimeoutException e) {
            return false;
        }
    }
}
