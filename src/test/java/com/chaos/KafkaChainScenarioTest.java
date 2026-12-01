package com.chaos;

import static org.assertj.core.api.Assertions.assertThat;

import static com.chaos.support.HttpProbe.probe;

import com.chaos.config.KafkaChainConfig;
import com.chaos.injector.FaultHandle;
import com.chaos.injector.FaultInjector;
import com.chaos.injector.RestoreFailedException;
import com.chaos.injector.FaultKind;
import com.chaos.injector.Verification;
import com.chaos.injector.FaultSpec;
import com.chaos.plan.RunPlanner;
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
import com.chaos.support.Dependency;
import com.chaos.support.HttpProbe;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Kafka <b>소비 체인</b> 시나리오 — "발행 → 소비 → 결과 조회"를 실제로 태운다. 대상의 kafkaChain 블록이
 * 토픽·결과 엔드포인트·집계 필드를 정한다. kafkaChain 대상이 없으면 오류 없이 넘어가고 meta.json 에 남는다.
 *
 * <ul>
 *   <li>K1 — 정상일 때 발행한 이벤트가 소비·반영되는가</li>
 *   <li>K2 — 브로커 링크 장애 중 발행한 이벤트가 복구 후 따라잡히는가(유실 vs 재개)</li>
 * </ul>
 * 발행은 호스트 리스너로 해서(프록시 미경유) 서비스 링크가 끊긴 동안에도 가능하다.
 */
class KafkaChainScenarioTest {

    static List<RunUnit> units() {
        return RunPlanner.kafkaChainUnits(ScenarioClassSupport.config());
    }

    @ParameterizedTest(name = "{0}", allowZeroInvocations = true)
    @MethodSource("units")
    @ChaosScenario
    void consumptionChain(RunUnit unit) {
        assertThat(ScenarioClassSupport.execute(unit, (stack, env) -> run(unit, stack, env)))
                .isEqualTo(unit.scenarios().size());
    }

    private static List<Cell> run(RunUnit unit, ChaosStack stack, StackScenarioEnv env) {
        List<Cell> out = new ArrayList<>();
        try {
            return run(unit, stack, env, out);
        } catch (RuntimeException e) {
            // K1 을 측정한 뒤 K2 단계에서 예외가 나도 K1 셀을 잃지 않는다
            throw out.isEmpty() ? e : new ScenarioClassSupport.PartialCellsException(out, e);
        }
    }

    private static List<Cell> run(RunUnit unit, ChaosStack stack, StackScenarioEnv env, List<Cell> out) {
        RunContext ctx = RunContext.current();
        KafkaChainConfig kc = unit.target().kafkaChain();
        String img = env.imageId();
        String rev = env.sourceRev();
        String base = stack.baseUri();
        HttpProbe.Result baseline = probe(base, kc.resultPath(), 10);
        if (!baseline.responded() || baseline.status() != 200) {
            for (ScenarioId s : unit.scenarios()) {
                out.add(ScenarioRunner.cell(unit, s, Verdict.INVALID, false, false, "INVALID(baseline 실패)", img, rev, ctx));
            }
            return out;
        }
        long start = value(stack, kc);
        publish(stack, kc);
        boolean consumed = await(stack, kc, start + 1, 60);
        // K1 측정은 K2 의 전제라 항상 하지만, 셀은 계획에 있을 때만 남긴다
        if (unit.scenarios().contains(ScenarioId.K1)) {
            out.add(cell(unit, ScenarioId.K1, consumed, consumed,
                consumed ? "발행 1건이 60s 내 집계 반영(" + kc.jsonPath() + " " + start + "→" + (start + 1) + ")"
                        : "60s 내 미반영(" + kc.jsonPath() + "=" + value(stack, kc) + ")", img, rev, ctx));
        }
        if (!unit.scenarios().contains(ScenarioId.K2)) {
            return out;
        }
        if (!consumed) {
            out.add(ScenarioRunner.cell(unit, ScenarioId.K2, Verdict.INVALID, false, false,
                    "INVALID(소비 체인이 정상 동작하지 않아 K2 판정 불가)", img, rev, ctx));
            return out;
        }
        // K2 도 ScenarioRunner 와 같은 주입 규칙을 따른다(N/S, 주입 실패, 미검증 표식, 원복 실패)
        FaultInjector inj = stack.injector();
        if (!inj.supported(Dependency.KAFKA).contains(FaultKind.DOWN_REFUSE)) {
            out.add(ScenarioRunner.cell(unit, ScenarioId.K2, Verdict.NS, false, false,
                    "N/S: " + inj.name() + " 은(는) DOWN_REFUSE 미지원", img, rev, ctx));
            return out;
        }
        long before = value(stack, kc);
        long t0 = System.nanoTime();
        FaultHandle h;
        try {
            h = inj.inject(FaultSpec.down(Dependency.KAFKA));
        } catch (RuntimeException e) {
            out.add(ScenarioRunner.cell(unit, ScenarioId.K2, Verdict.INVALID, false, false,
                    "INVALID(주입 실패: " + e.getMessage() + ")", img, rev, ctx));
            return out;
        }
        long injectMs = (System.nanoTime() - t0) / 1_000_000;
        Verification va = Verification.UNVERIFIED;
        boolean consumedWhileDown = false;
        boolean restored = true;
        long recoverMs = 0;
        try {
            va = h.verifyActive();
            if (va != Verification.INACTIVE) {
                publish(stack, kc);
                consumedWhileDown = await(stack, kc, before + 1, 15);
            }
        } finally {
            long r0 = System.nanoTime();
            try {
                h.close();
            } catch (RestoreFailedException e) {
                restored = false;
            }
            recoverMs = (System.nanoTime() - r0) / 1_000_000;
            ScenarioRunner.recordInjection(ctx, inj, unit.target().name(), ScenarioId.K2, FaultKind.DOWN_REFUSE,
                    injectMs, recoverMs, va, restored ? inj.verifyClean(Dependency.KAFKA) : Verification.ACTIVE,
                    restored ? null : "restore failed", Dependency.KAFKA, unit.wiring(), 1);
        }
        if (va == Verification.INACTIVE) {
            out.add(ScenarioRunner.cell(unit, ScenarioId.K2, Verdict.INVALID, false, false,
                    "INVALID(주입 실패: verifyActive=INACTIVE)", img, rev, ctx));
            return out;
        }
        boolean caughtUp = restored && await(stack, kc, before + 1, 90);
        String mark = (va == Verification.UNVERIFIED ? " (주입 미검증)" : "") + (restored ? "" : " restore-failed");
        out.add(cell(unit, ScenarioId.K2, caughtUp, caughtUp && !consumedWhileDown,
                (caughtUp ? "장애 중 발행분을 복구 후 90s 내 따라잡음"
                        : "복구 후 90s 내 미반영 — 이벤트 유실 가능(" + kc.jsonPath() + "=" + value(stack, kc) + ")") + mark,
                img, rev, ctx));
        return out;
    }

    private static Cell cell(RunUnit u, ScenarioId s, boolean min, boolean ideal, String ev, String img, String rev,
                             RunContext ctx) {
        return ScenarioRunner.cell(u, s, min ? Verdict.PASS : Verdict.RED, min, ideal, ev, img, rev, ctx);
    }

    private static void publish(ChaosStack stack, KafkaChainConfig kc) {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, stack.kafkaBootstrapForHost());
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 30000);
        props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 15000);
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
            producer.send(new ProducerRecord<>(kc.topic(), kc.renderPayload())).get();
        } catch (Exception e) {
            throw new IllegalStateException("Kafka 발행 실패", e);
        }
    }

    /** 결과 엔드포인트의 집계 필드 값. 조회 실패 시 -1. */
    private static long value(ChaosStack stack, KafkaChainConfig kc) {
        try {
            var client = java.net.http.HttpClient.newHttpClient();
            var req = java.net.http.HttpRequest.newBuilder(java.net.URI.create(stack.baseUri() + kc.resultPath()))
                    .timeout(Duration.ofSeconds(10)).GET().build();
            String body = client.send(req, java.net.http.HttpResponse.BodyHandlers.ofString()).body();
            var m = Pattern.compile("\"" + Pattern.quote(kc.jsonPath()) + "\"\\s*:\\s*(\\d+)").matcher(body);
            return m.find() ? Long.parseLong(m.group(1)) : -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        } catch (Exception e) {
            return -1;
        }
    }

    private static boolean await(ChaosStack stack, KafkaChainConfig kc, long atLeast, int maxSec) {
        try {
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(maxSec)).pollInterval(Duration.ofSeconds(2))
                    .until(() -> value(stack, kc) >= atLeast);
            return true;
        } catch (org.awaitility.core.ConditionTimeoutException e) {
            return false;
        }
    }

    @AfterAll
    static void finish() {
        ScenarioClassSupport.finish();
    }
}
