package com.chaos.report;

import com.chaos.config.CommandInjectorConfig;
import com.chaos.config.HarnessConfig;
import com.chaos.config.InjectorConfig;
import com.chaos.injector.FaultKind;
import com.chaos.injector.InjectionPoint;
import com.chaos.injector.VerifyMode;
import java.util.EnumSet;
import java.util.Set;

/** 비교 매트릭스 표 1의 주입기 개요(설정에서 만든다 — 주입기 인스턴스를 만들지 않는다). */
public record InjectorInfo(String name, String tool, String version, InjectionPoint point, String unit, VerifyMode mode,
                           Set<FaultKind> supported) {

    public static InjectorInfo of(String name, InjectorConfig ic, HarnessConfig cfg) {
        if (ic instanceof CommandInjectorConfig c) {
            Set<FaultKind> s = EnumSet.noneOf(FaultKind.class);
            c.faults().forEach((k, v) -> v.ifPresent(x -> s.add(k)));
            return new InjectorInfo(name, c.tool() == null ? "command" : c.tool(),
                    c.toolVersion() == null ? "-" : c.toolVersion(), c.injectionPoint(), c.unit(), c.verifyMode(), s);
        }
        String img = cfg.stack().toxiproxyImage();
        return new InjectorInfo(name, "Toxiproxy", img.substring(img.lastIndexOf(':') + 1), InjectionPoint.NETWORK_PROXY,
                "TCP 스트림(프록시)", VerifyMode.INDEPENDENT, EnumSet.copyOf(com.chaos.injector.ToxiproxyInjector.SUPPORTED));
    }
}
