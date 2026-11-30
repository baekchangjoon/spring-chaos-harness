package com.chaos.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class StackVarsTest {

    @Test
    @DisplayName("REQ-070: 서비스가 있으면 service.port 와 stack.id 가 변수에 들어간다")
    void servicePortAndStackId() {
        Map<String, String> v = StackVars.compute("db-id", "db", 3306, "svc-id", 8080, "run1", "stk1");
        assertThat(v).containsEntry("dep.container", "db-id").containsEntry("dep.host", "db")
                .containsEntry("dep.port", "3306").containsEntry("service.container", "svc-id")
                .containsEntry("service.port", "8080").containsEntry("run.id", "run1").containsEntry("stack.id", "stk1");
        Map<String, String> noSvc = StackVars.compute("db-id", "db", 3306, null, null, "run1", "stk1");
        assertThat(noSvc).doesNotContainKeys("service.container", "service.port").containsKey("stack.id");
    }

    @Test
    @DisplayName("REQ-073: 스택 ID 는 형식이 고정이고 연속 호출마다 다르다")
    void stackIdUniquePerStack() {
        String a = StackVars.newStackId("20261130-221500-ab12");
        String b = StackVars.newStackId("20261130-221500-ab12");
        assertThat(a).matches("ab12-\\d{3}-[0-9a-f]{4}");
        assertThat(a).isNotEqualTo(b);
    }
}
