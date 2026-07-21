package com.chaos.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.chaos.support.ChaosStack;
import com.chaos.support.HarnessSelfTestTag;
import com.chaos.support.Targets;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;

/** REQ-013: 스택 종료 후 컨테이너 잔존 0 검증. */
@HarnessSelfTestTag
class LeakGateTest {

    @Test
    @DisplayName("REQ-013: 스택 close 후 test-run 라벨 컨테이너 잔존 0")
    void noResidualContainers() {
        try (ChaosStack stack = ChaosStack.forTarget(Targets.DIARY)) {
            stack.start();
            // 기동 중에는 라벨 컨테이너가 존재한다(주입 스택 구성 확인)
            assertThat(labeledContainerCount()).isGreaterThan(0);
        }
        // close 후 비동기 제거를 감안해 최대 15s 내 0 이 되어야 한다
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> assertThat(labeledContainerCount())
                        .as("스위트가 만든 컨테이너 잔존").isZero());
    }

    private static long labeledContainerCount() {
        return DockerClientFactory.instance().client()
                .listContainersCmd().withShowAll(true)
                .withLabelFilter(Map.of("test-run", ChaosStack.RUN_ID)).exec()
                .size();
    }
}
