package com.chaos.injector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chaos.support.Dependency;
import com.chaos.support.Unit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class ToxiproxyInjectorTest {

    @Test
    @DisplayName("REQ-066: Toxiproxy 는 CALL_ERROR 를 지원하지 않고, 스택 기동 전에도 미지원 예외를 먼저 낸다")
    void callErrorUnsupported() {
        ToxiproxyInjector inj = new ToxiproxyInjector("toxiproxy");
        assertThat(inj.supported(Dependency.DB)).doesNotContain(FaultKind.CALL_ERROR)
                .contains(FaultKind.DOWN_REFUSE, FaultKind.LATENCY, FaultKind.BANDWIDTH);
        assertThatThrownBy(() -> inj.inject(FaultSpec.callError(Dependency.DB)))
                .isInstanceOf(UnsupportedFaultException.class);
    }

    @Test
    @DisplayName("REQ-065: Toxiproxy 의 주입 단위와 확인 방식은 고정값이다")
    void unitAndVerifyMode() {
        ToxiproxyInjector inj = new ToxiproxyInjector("toxiproxy");
        assertThat(inj.unit()).isEqualTo("TCP 스트림(프록시)");
        assertThat(inj.verifyMode()).isEqualTo(VerifyMode.INDEPENDENT);
        assertThat(inj.prepareFailure()).isEmpty();
    }

    @Test
    @DisplayName("REQ-111: Toxiproxy 지원 집합은 명시 6종이고 CPU_SATURATE 주입은 UnsupportedFaultException")
    void explicitSupportedSet() {
        ToxiproxyInjector inj = new ToxiproxyInjector("toxiproxy");
        java.util.Set<FaultKind> six = java.util.EnumSet.of(FaultKind.DOWN_REFUSE, FaultKind.DOWN_BLACKHOLE,
                FaultKind.LATENCY, FaultKind.RESET, FaultKind.TIMEOUT, FaultKind.BANDWIDTH);
        for (Dependency d : Dependency.values()) {
            assertThat(inj.supported(d)).as(d.name()).isEqualTo(six);
        }
        assertThatThrownBy(() -> inj.inject(FaultSpec.cpuSaturate(4))).isInstanceOf(UnsupportedFaultException.class);
        assertThatThrownBy(() -> inj.inject(FaultSpec.memPressure(1, 85, 1, 1)))
                .isInstanceOf(UnsupportedFaultException.class);
    }
}
