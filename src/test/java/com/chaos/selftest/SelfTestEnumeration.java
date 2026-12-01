package com.chaos.selftest;

import com.chaos.config.CommandInjectorConfig;
import com.chaos.config.HarnessConfig;
import com.chaos.config.HookConfig;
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

    /** selfTest: resource 주입기(ResourceInjectorSelfTest 만 열거한다, REQ-134). */
    public static List<String> resourceInjectors(HarnessConfig cfg) {
        return cfg.injectors().entrySet().stream().filter(e -> mode(e.getValue()) == SelfTestMode.RESOURCE)
                .map(java.util.Map.Entry::getKey).sorted().toList();
    }

    /**
     * 장애가 걸려 있는 동안 라벨 붙은 보조 컨테이너가 떠 있어야 하는 주입기인가(REQ-073 라벨 검사의 공허한 통과 방지).
     * 의존성 범위 prepare(사이드카)나 상주 Pumba 컨테이너(-d)를 쓰는 경우다. 일회성 --rm 컨테이너만 쓰는 어댑터는 아니다.
     */
    public static boolean expectsLiveHelper(CommandInjectorConfig c) {
        if (c.prepare() != null && c.prepare().scope() == HookConfig.Scope.DEPENDENCY) {
            return true;
        }
        return c.faults().values().stream().flatMap(java.util.Optional::stream)
                .anyMatch(f -> !f.inject().isEmpty() && f.inject().get(0).endsWith("pumba.sh"));
    }

    /** 보조 컨테이너 라벨 검사. 문제가 없으면 empty. labeled=세 라벨이 다 붙은 수, stackLabeled=chaos.stack 라벨 수. */
    public static java.util.Optional<String> helperLabelProblem(long labeled, long stackLabeled, boolean expectHelper) {
        if (expectHelper && labeled == 0) {
            return java.util.Optional.of("장애 중 보조 컨테이너가 있어야 하는데 세 라벨이 붙은 컨테이너가 0개다");
        }
        if (labeled != stackLabeled) {
            return java.util.Optional.of("세 라벨이 다 붙은 보조 컨테이너 " + labeled + " / chaos.stack 라벨 " + stackLabeled);
        }
        return java.util.Optional.empty();
    }
}
