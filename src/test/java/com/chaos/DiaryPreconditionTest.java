package com.chaos;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import com.chaos.support.ChaosStack;
import com.chaos.support.Precondition;
import com.chaos.support.Targets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-001: diary 스택 기동 및 정상상태 확립. */
class DiaryPreconditionTest {

    @Test
    @Precondition
    @DisplayName("REQ-001: diary 스택이 기동하고 /actuator/health 가 UP")
    void health_up_and_baseline_2xx() {
        try (ChaosStack stack = ChaosStack.forTarget(Targets.DIARY)) {
            stack.start();
            given().baseUri(stack.baseUri())
                    .when().get(Targets.DIARY.healthPath())
                    .then().statusCode(200)
                    .body("status", equalTo("UP"));
        }
    }
}
