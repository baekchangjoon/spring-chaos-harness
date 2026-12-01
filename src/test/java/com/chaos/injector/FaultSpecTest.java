package com.chaos.injector;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.Dependency;
import com.chaos.support.Unit;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class FaultSpecTest {

    @Test
    @DisplayName("REQ-109: cpuSaturate(4) 는 SERVICE 대상 CPU_SATURATE 이고 params 는 workers 하나다")
    void cpuSaturateParams() {
        FaultSpec s = FaultSpec.cpuSaturate(4);
        assertThat(s.kind()).isEqualTo(FaultKind.CPU_SATURATE);
        assertThat(s.dependency()).isEqualTo(Dependency.SERVICE);
        assertThat(s.params()).isEqualTo(Map.of("workers", 4L));
    }

    @Test
    @DisplayName("REQ-109: memPressure 는 SERVICE 대상 MEM_PRESSURE 이고 params 4개(bytes, pct, activeMb, cleanMb)를 싣는다")
    void memPressureParams() {
        FaultSpec s = FaultSpec.memPressure(335544320L, 85, 683, 587);
        assertThat(s.kind()).isEqualTo(FaultKind.MEM_PRESSURE);
        assertThat(s.dependency()).isEqualTo(Dependency.SERVICE);
        assertThat(s.params()).isEqualTo(Map.of("bytes", 335544320L, "pct", 85L, "activeMb", 683L, "cleanMb", 587L));
    }
}
