package com.chaos;

import static io.restassured.RestAssured.given;

import com.chaos.config.ConfigLoader;
import com.chaos.config.TargetConfig;
import com.chaos.image.ImageFreshness;
import com.chaos.injector.ToxiproxyInjector;
import com.chaos.injector.FaultHandle;
import com.chaos.injector.FaultSpec;
import com.chaos.support.ChaosStack;
import com.chaos.support.Dependency;
import com.chaos.support.HttpProbe;
import com.chaos.support.Precondition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** REQ-001/REQ-017: 설정의 각 대상 스택 기동 및 정상상태 확립. */
class ServicePreconditionTest {

    static List<TargetConfig> targets() {
        return ConfigLoader.loadDefault().targets();
    }

    @ParameterizedTest(name = "REQ-001: {0} 스택 기동·health UP·baseline 2xx")
    @MethodSource("targets")
    @Precondition
    void stack_starts_and_baseline_ok(TargetConfig target) {
        // REQ-046: 이미지 노후 점검(기본 경고, -Pchaos.strictImages=true 면 실패)
        ImageFreshness.enforce(ImageFreshness.check(target, ConfigLoader.rootDir()), ImageFreshness.strictFromSystem());
        // REQ-083: 선언된 변형 이미지도 같은 기준으로 점검한다
        for (String v : target.variants().keySet()) {
            ImageFreshness.enforce(ImageFreshness.checkVariant(target, v, ConfigLoader.rootDir()),
                    ImageFreshness.strictFromSystem());
        }
        try (ChaosStack stack = ChaosStack.forTarget(target, Map.of(),
                new ToxiproxyInjector("toxiproxy"))) {
            stack.start();
            given().baseUri(stack.baseUri())
                    .when().get(target.baseline())
                    .then().statusCode(200);
        }
    }

    @Test
    @Precondition
    @DisplayName("REQ-062: 공개 대상 스택에서 DB 장애가 프록시를 거쳐 서비스에 도달하고, 원복 후 30초 안에 복귀한다")
    void dbFaultReachesServiceThroughProxy() {
        var cfg = ConfigLoader.loadDefault();
        TargetConfig t = cfg.publicTargets().isEmpty() ? cfg.targets().get(0) : cfg.publicTargets().get(0);
        try (ChaosStack stack = ChaosStack.forTarget(t, Map.of(), new ToxiproxyInjector("toxiproxy"))) {
            stack.start();
            HttpProbe.Result base = HttpProbe.probe(stack.baseUri(), t.stimulus(), 10);
            assertThat(base.responded()).isTrue();
            HttpProbe.Result during;
            try (FaultHandle h = stack.injector().inject(FaultSpec.down(Dependency.DB))) {
                during = HttpProbe.probe(stack.baseUri(), t.stimulus(), 15);
            }
            assertThat(during.timedOut() || during.status() >= 500)
                    .as("장애가 서비스 응답(5xx 또는 타임아웃)에 드러나야 한다: " + during).isTrue();
            assertThat(HttpProbe.awaitBaseline(stack.baseUri(), t.stimulus(), base.status(), 30)).isTrue();
        }
    }
}
