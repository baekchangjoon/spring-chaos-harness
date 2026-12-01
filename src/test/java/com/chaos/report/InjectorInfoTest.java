package com.chaos.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.ConfigLoader;
import com.chaos.config.HarnessConfig;
import com.chaos.injector.FaultKind;
import com.chaos.support.Unit;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class InjectorInfoTest {

    static final Path ROOT = Path.of(System.getProperty("user.dir")).toAbsolutePath();

    @Test
    @DisplayName("REQ-111: InjectorInfo 의 toxiproxy 지원 집합은 명시 6종이고 자원 장애 종류를 광고하지 않는다")
    void toxiproxyExplicitSet() {
        HarnessConfig cfg = ConfigLoader.load(ROOT.resolve("config/ci-public.yaml"), Map.of(), ROOT);
        InjectorInfo info = InjectorInfo.of("toxiproxy", cfg.injectors().get("toxiproxy"), cfg);
        assertThat(info.supported()).isEqualTo(EnumSet.of(FaultKind.DOWN_REFUSE, FaultKind.DOWN_BLACKHOLE,
                FaultKind.LATENCY, FaultKind.RESET, FaultKind.TIMEOUT, FaultKind.BANDWIDTH));
    }
}
