package com.chaos.selftest;

import com.chaos.config.CommandInjectorConfig;
import com.chaos.config.HarnessConfig;
import com.chaos.config.InjectorConfig;
import com.chaos.config.SelfTestMode;
import java.util.List;

/** self-test 종류별 주입기 열거(REQ-067). 설정 순서를 유지한다. */
public final class SelfTestEnumeration {

    private SelfTestEnumeration() {
    }

    public static SelfTestMode mode(InjectorConfig ic) {
        return ic instanceof CommandInjectorConfig c ? c.selfTest() : SelfTestMode.INFRA;
    }

    public static List<String> infraInjectors(HarnessConfig cfg) {
        return cfg.injectors().entrySet().stream().filter(e -> mode(e.getValue()) == SelfTestMode.INFRA)
                .map(java.util.Map.Entry::getKey).sorted().toList();
    }

    public static List<String> serviceInjectors(HarnessConfig cfg) {
        return cfg.injectors().entrySet().stream().filter(e -> mode(e.getValue()) == SelfTestMode.SERVICE)
                .map(java.util.Map.Entry::getKey).sorted().toList();
    }
}
