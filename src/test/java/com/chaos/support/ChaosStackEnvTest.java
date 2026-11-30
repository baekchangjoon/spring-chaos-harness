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
}
