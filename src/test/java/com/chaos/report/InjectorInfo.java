package com.chaos.report;

import com.chaos.config.CommandInjectorConfig;
import com.chaos.config.HarnessConfig;
import com.chaos.config.InjectorConfig;
import com.chaos.injector.FaultKind;
import com.chaos.injector.InjectionPoint;
import com.chaos.injector.VerifyMode;
import java.util.EnumSet;
import java.util.Set;

/**
 * 비교 매트릭스 표 1의 주입기 개요(설정에서 만든다 — 주입기 인스턴스를 만들지 않는다). 같은 이름 주입기가 설정마다 버전·unit 이
 * 다를 수 있어(cm4sb 4.0.0/2.7.2/3.2.2) 표 1 의 키는 (설정 파일, 주입기)다(3단계 설계 5.7, REQ-138).
 *
 * @param config 주입기를 정의한 설정 파일 이름(예: compare-petclinic.yaml). 모르면 null
 */
public record InjectorInfo(String name, String tool, String version, InjectionPoint point, String unit, VerifyMode mode,
                           Set<FaultKind> supported, String config) {

    /** 설정 파일을 모르는 개요(테스트 픽스처 등). */
    public InjectorInfo(String name, String tool, String version, InjectionPoint point, String unit, VerifyMode mode,
                        Set<FaultKind> supported) {
        this(name, tool, version, point, unit, mode, supported, null);
    }

    public static InjectorInfo of(String name, InjectorConfig ic, HarnessConfig cfg) {
        if (ic instanceof CommandInjectorConfig c) {
            Set<FaultKind> s = EnumSet.noneOf(FaultKind.class);
            c.faults().forEach((k, v) -> v.ifPresent(x -> s.add(k)));
            return new InjectorInfo(name, c.tool() == null ? "command" : c.tool(),
                    c.toolVersion() == null ? "-" : c.toolVersion(), c.injectionPoint(), c.unit(), c.verifyMode(), s,
                    configName(cfg));
        }
        String img = cfg.stack().toxiproxyImage();
        return new InjectorInfo(name, "Toxiproxy", img.substring(img.lastIndexOf(':') + 1), InjectionPoint.NETWORK_PROXY,
                "TCP 스트림(프록시)", VerifyMode.INDEPENDENT, EnumSet.copyOf(com.chaos.injector.ToxiproxyInjector.SUPPORTED),
                configName(cfg));
    }

    private static String configName(HarnessConfig cfg) {
        return cfg.file() == null ? null : cfg.file().getFileName().toString();
    }
}
