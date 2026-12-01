package com.chaos.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.DbConfig;
import com.chaos.config.Dependencies;
import com.chaos.config.TargetConfig;
import com.chaos.config.Visibility;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class ChaosStackEnvTest {

    @Test
    @DisplayName("REQ-069: 스택은 주입기 기여 env 를 대상 env 뒤에 적용하고 ${chaos.target.profile} 을 치환한다")
    void serviceEnvMergedAndSubstituted() {
        TargetConfig t = new TargetConfig("petclinic", "img", 8080, "mysql", "/h", "/b", "/s",
                new DbConfig(DbKind.MYSQL, "s", null), Map.of("SPRING_PROFILES_ACTIVE", "x", "A", "1"),
                Dependencies.NONE, null, null, Visibility.PUBLIC);
        Map<String, String> env = ChaosStack.serviceEnvFor(t,
                Map.of("SPRING_PROFILES_ACTIVE", "${chaos.target.profile},chaos-monkey"));
        assertThat(env).containsEntry("SPRING_PROFILES_ACTIVE", "mysql,chaos-monkey").containsEntry("A", "1");
    }

    @Test
    @DisplayName("REQ-108: SERVICE 대상 변수는 dep.* 없이 service.container·service.port·run.id·stack.id 만 준다")
    void serviceVarsHaveNoDep() {
        Map<String, String> v = ChaosStack.varsFor(Dependency.SERVICE, null, 0, "svc-id", 8080, "run1", "stk1");
        assertThat(v).containsEntry("service.container", "svc-id").containsEntry("service.port", "8080")
                .containsEntry("run.id", "run1").containsEntry("stack.id", "stk1");
        assertThat(v.keySet()).noneMatch(k -> k.startsWith("dep."));
        Map<String, String> db = ChaosStack.varsFor(Dependency.DB, "db-id", 3306, "svc-id", 8080, "run1", "stk1");
        assertThat(db).containsEntry("dep.container", "db-id").containsEntry("dep.host", "db");
    }

    @Test
    @DisplayName("REQ-110: ${chaos.db.kind} 는 스택 범위 변수로 대상 DbKind 를 mysql|postgres 로 준다(SERVICE·DB 대상 모두)")
    void dbKindVar() {
        assertThat(ChaosStack.varsFor(Dependency.SERVICE, null, 0, "svc", 8080, "r", "s", DbKind.MYSQL))
                .containsEntry("db.kind", "mysql");
        assertThat(ChaosStack.varsFor(Dependency.DB, "db-id", 5432, "svc", 8080, "r", "s", DbKind.POSTGRES))
                .containsEntry("db.kind", "postgres");
    }
}
