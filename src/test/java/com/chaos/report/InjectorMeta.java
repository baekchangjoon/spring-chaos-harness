package com.chaos.report;

import com.chaos.injector.InjectionPoint;
import java.util.List;

/** 주입기 고정 메타(customize 가 선언한 것). 저널 요약 머리에 쓴다. */
public record InjectorMeta(InjectionPoint point, List<String> caps, List<String> sidecars, List<String> env,
                           String unit, String verifyMode) {

    /** 1단계 형식(unit·verifyMode 없음). */
    public InjectorMeta(InjectionPoint point, List<String> caps, List<String> sidecars, List<String> env) {
        this(point, caps, sidecars, env, null, null);
    }
}
