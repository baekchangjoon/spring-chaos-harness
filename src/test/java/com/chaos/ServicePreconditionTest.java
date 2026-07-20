package com.chaos;

import static io.restassured.RestAssured.given;

import com.chaos.support.ChaosStack;
import com.chaos.support.ChaosTarget;
import com.chaos.support.Precondition;
import com.chaos.support.Targets;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** REQ-001: 각 서비스 스택 기동 및 정상상태 확립. */
class ServicePreconditionTest {

    static List<ChaosTarget> targets() {
        return Targets.ALL;
    }

    @ParameterizedTest(name = "REQ-001: {0} 스택 기동·health UP·baseline 2xx")
    @MethodSource("targets")
    @Precondition
    void stack_starts_and_baseline_ok(ChaosTarget target) {
        try (ChaosStack stack = ChaosStack.forTarget(target)) {
            stack.start();
            given().baseUri(stack.baseUri())
                    .when().get(target.baselineReadPath())
                    .then().statusCode(200);
        }
    }
}
