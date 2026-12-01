package com.chaos.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chaos.config.Domain;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class StackWiringTest {

    @Test
    @DisplayName("REQ-107: SERVICE 는 프록시·배선 대상이 아니라 alias·proxyPort 가 IllegalArgumentException")
    void serviceHasNoProxy() {
        assertThatThrownBy(() -> StackWiring.alias(Dependency.SERVICE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StackWiring.proxyPort(Dependency.SERVICE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(StackWiring.alias(Dependency.DB)).isEqualTo("db");
        assertThat(StackWiring.proxyPort(Dependency.DB)).isEqualTo(8666);
    }

    @Test
    @DisplayName("REQ-107: Domain.SERVICE 는 SPI 경유이고 의존성은 Dependency.SERVICE 다")
    void serviceDomainViaSpi() {
        assertThat(Domain.SERVICE.viaSpi()).isTrue();
        assertThat(Domain.SERVICE.dependency()).isEqualTo(Dependency.SERVICE);
    }
}
