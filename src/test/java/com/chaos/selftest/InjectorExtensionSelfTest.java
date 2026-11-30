package com.chaos.selftest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.chaos.config.ConfigLoader;
import com.chaos.config.HarnessConfig;
import com.chaos.config.TargetConfig;
import com.chaos.config.Wiring;
import com.chaos.injector.ToxiproxyInjector;
import com.chaos.support.ChaosStack;
import com.chaos.support.Dependency;
import com.chaos.support.HarnessSelfTestTag;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;

/** REQ-029/030: 2단계 도구가 쓸 확장점(customize·onStackStarted·direct 배선)이 실제로 동작한다. */
@HarnessSelfTestTag
class InjectorExtensionSelfTest {

    static TargetConfig gateTarget(HarnessConfig cfg) {
        return cfg.publicTargets().isEmpty() ? cfg.targets().get(0) : cfg.publicTargets().get(0);
    }

    private static String[] env(String containerId) {
        return DockerClientFactory.instance().client().inspectContainerCmd(containerId).exec().getConfig().getEnv();
    }

    @Test
    @DisplayName("REQ-029: customize 로 추가한 사이드카·서비스 env 가 적용되고 onStackStarted 가 컨테이너 ID 를 받으며, 정리된다")
    void sidecarCustomization() {
        HarnessConfig cfg = ConfigLoader.loadDefault();
        SidecarProbeInjector inj = new SidecarProbeInjector();
        String sidecarId;
        try (ChaosStack stack = ChaosStack.forTarget(gateTarget(cfg), Map.of(), inj)) {
            stack.start();
            sidecarId = stack.context().containerId(SidecarProbeInjector.ALIAS);
            var labels = DockerClientFactory.instance().client().inspectContainerCmd(sidecarId).exec()
                    .getConfig().getLabels();
            assertThat(labels).containsEntry("test-run", ChaosStack.RUN_ID);
            String serviceId = stack.context().containerId("service");
            assertThat(Arrays.asList(env(serviceId))).contains("CHAOS_SIDECAR=1");
            assertThat(inj.seenServiceId()).isEqualTo(serviceId);
        }
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(
                DockerClientFactory.instance().client().listContainersCmd().withShowAll(true)
                        .withIdFilter(java.util.List.of(sidecarId)).exec()).isEmpty());
    }

    @Test
    @DisplayName("REQ-030: wiring DB=direct 면 서비스가 프록시를 거치지 않고 db 에 직결한다")
    void directWiringDb() {
        HarnessConfig cfg = ConfigLoader.loadDefault();
        try (ChaosStack stack = ChaosStack.forTarget(gateTarget(cfg), Map.of(Dependency.DB, Wiring.DIRECT),
                new ToxiproxyInjector("toxiproxy"))) {
            stack.start();
            assertThat(stack.context().wiring(Dependency.DB)).isEqualTo(Wiring.DIRECT);
            assertThat(Arrays.stream(env(stack.context().containerId("service")))
                    .filter(e -> e.startsWith("SPRING_DATASOURCE_URL=")).findFirst().orElseThrow())
                    .contains("//db:").doesNotContain("toxiproxy");
        }
    }
}
