package com.chaos.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.chaos.config.ConfigLoader;
import com.chaos.config.HarnessConfig;
import com.chaos.config.TargetConfig;
import com.chaos.injector.ToxiproxyInjector;
import com.chaos.support.ChaosStack;
import com.chaos.support.HarnessSelfTestTag;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;

/** REQ-013/049: 스택 종료 후 이 실행(test-run=RUN_ID)의 컨테이너·네트워크 잔존 0. */
@HarnessSelfTestTag
class LeakGateTest {

    @Test
    @DisplayName("REQ-049: 스택 close 후 test-run 라벨 컨테이너·네트워크·이미지 잔존 0")
    void noResidualContainers() {
        HarnessConfig cfg = ConfigLoader.loadDefault();
        TargetConfig t;
        if (cfg.publicTargets().isEmpty()) {
            System.err.println("경고: public 대상이 없어 첫 대상으로 누수 게이트를 돈다");
            t = cfg.targets().get(0);
        } else {
            t = cfg.publicTargets().get(0);
        }
        try (ChaosStack stack = ChaosStack.forTarget(t, Map.of(), new ToxiproxyInjector("toxiproxy"))) {
            stack.start();
            assertThat(containers()).isGreaterThan(0);
            assertThat(networks()).isGreaterThan(0);
        }
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
            assertThat(containers()).as("컨테이너 잔존").isZero();
            assertThat(networks()).as("네트워크 잔존").isZero();
            assertThat(images()).as("이미지 잔존").isZero();
        });
    }

    private static Map<String, String> label() {
        return Map.of("test-run", ChaosStack.RUN_ID);
    }

    private static long containers() {
        return DockerClientFactory.instance().client().listContainersCmd().withShowAll(true)
                .withLabelFilter(label()).exec().size();
    }

    private static long images() {
        return DockerClientFactory.instance().client().listImagesCmd()
                .withLabelFilter(label()).exec().size();
    }

    private static long networks() {
        return DockerClientFactory.instance().client().listNetworksCmd()
                .withFilter("label", List.of("test-run=" + ChaosStack.RUN_ID)).exec().size();
    }
}
