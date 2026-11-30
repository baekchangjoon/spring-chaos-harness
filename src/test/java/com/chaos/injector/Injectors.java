package com.chaos.injector;

import com.chaos.config.CommandInjectorConfig;
import com.chaos.config.HarnessConfig;
import com.chaos.config.InjectorConfig;
import com.chaos.config.ToxiproxyInjectorConfig;

/** 설정의 주입기 이름 → 인스턴스. 스택마다 새로 만든다(주입기는 스택 컨텍스트를 붙잡는다). */
public final class Injectors {

    private Injectors() {
    }

    public static FaultInjector create(String name, HarnessConfig cfg) {
        InjectorConfig ic = cfg.injectors().get(name);
        if (ic == null) {
            throw new IllegalArgumentException("설정에 없는 주입기: " + name);
        }
        return switch (ic) {
            case ToxiproxyInjectorConfig t -> new ToxiproxyInjector(name);
            case CommandInjectorConfig c -> new CommandInjector(name, c,
                    com.chaos.report.RunContext.current().dir().resolve("cmd"), cfg.root(),
                    com.chaos.report.RunContext.current());
        };
    }
}
