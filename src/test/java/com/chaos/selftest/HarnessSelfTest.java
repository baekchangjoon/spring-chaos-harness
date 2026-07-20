package com.chaos.selftest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.chaos.support.ChaosStack;
import com.chaos.support.HarnessSelfTestTag;
import com.chaos.support.Targets;
import java.sql.Connection;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 하니스 자체 정확성 — 장애가 실제로 주입/복구되는지(diary/PG로 검증). */
@HarnessSelfTestTag
class HarnessSelfTest {

    private static void probeSelect(ChaosStack stack) throws Exception {
        try (Connection c = stack.probeConnection()) {
            c.createStatement().execute("select 1");
        }
    }

    @Test
    @DisplayName("REQ-003: dbDown 주입 시 프록시 경유 프로브 연결이 실패")
    void dbDownBlocksProbe() throws Exception {
        try (ChaosStack stack = ChaosStack.forTarget(Targets.DIARY)) {
            stack.start();
            probeAssertOk(stack); // 정상상태 확인

            stack.faults().dbDown();
            assertThatThrownBy(() -> probeSelect(stack)).isInstanceOf(Exception.class);
        }
    }

    @Test
    @DisplayName("REQ-004: dbRecover 후 프로브 연결이 30s 내 정상 복귀")
    void dbRecoverRestoresConnection() {
        try (ChaosStack stack = ChaosStack.forTarget(Targets.DIARY)) {
            stack.start();
            stack.faults().dbDown();
            assertThatThrownBy(() -> probeSelect(stack)).isInstanceOf(Exception.class);

            stack.faults().dbRecover();
            await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500))
                    .untilAsserted(() -> probeAssertOk(stack));
        }
    }

    @Test
    @DisplayName("REQ-003: dbLatency 주입 시 프로브 왕복이 지연됨")
    void dbLatencyDelaysProbe() {
        try (ChaosStack stack = ChaosStack.forTarget(Targets.DIARY)) {
            stack.start();
            stack.faults().dbLatency(1500);
            long startNanos = System.nanoTime();
            try {
                probeSelect(stack);
            } catch (Exception ignored) {
                // 지연 자체를 측정하는 것이 목적
            }
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
            assertThat(elapsedMs).isGreaterThanOrEqualTo(1000);
        }
    }

    private static void probeAssertOk(ChaosStack stack) throws Exception {
        try (Connection c = stack.probeConnection()) {
            assertThat(c.isValid(2)).isTrue();
        }
    }
}
