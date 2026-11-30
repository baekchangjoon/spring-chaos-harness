package com.chaos;

import static io.restassured.RestAssured.given;

import com.chaos.config.ConfigLoader;
import com.chaos.config.TargetConfig;
import com.chaos.injector.Injectors;
import com.chaos.support.ChaosStack;
import com.chaos.support.Precondition;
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
        try (ChaosStack stack = ChaosStack.forTarget(target, Map.of(),
                Injectors.create("toxiproxy", ConfigLoader.loadDefault()))) {
            stack.start();
            given().baseUri(stack.baseUri())
                    .when().get(target.baseline())
                    .then().statusCode(200);
        }
    }
}
