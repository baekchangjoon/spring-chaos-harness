package com.chaos.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.ServiceContribution;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class ServiceEnvTest {

    @Test
    @DisplayName("REQ-069: 기여 env 는 대상 env 뒤에 적용되고 ${chaos.target.profile} 을 치환한다")
    void overridesTargetEnvAndSubstitutesProfile() {
        Map<String, String> out = ServiceEnv.compute(Map.of("SPRING_PROFILES_ACTIVE", "docker", "A", "1"), "mysql",
                new ServiceContribution(null, Map.of("SPRING_PROFILES_ACTIVE", "${chaos.target.profile},chaos-monkey")));
        assertThat(out).containsEntry("SPRING_PROFILES_ACTIVE", "mysql,chaos-monkey").containsEntry("A", "1");
        assertThat(ServiceEnv.compute(Map.of("A", "1"), "p", null)).containsExactlyEntriesOf(Map.of("A", "1"));
    }
}
