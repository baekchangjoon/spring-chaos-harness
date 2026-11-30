package com.chaos.config;

import com.chaos.injector.FaultKind;
import com.chaos.injector.InjectionPoint;
import com.chaos.injector.VerifyMode;
import java.util.Map;
import java.util.Optional;

/**
 * 명령 주입기. faults 는 모든 FaultKind 를 담는다. Optional.empty() = unsupported.
 * 2단계: 주입 지점·단위·확인 방식(필수), self-test 종류, 서비스 기여, prepare/cleanup 훅.
 */
public record CommandInjectorConfig(Map<FaultKind, Optional<FaultCommandConfig>> faults, InjectionPoint injectionPoint,
                                    String unit, VerifyMode verifyMode, SelfTestMode selfTest, String selfTestTarget,
                                    int hookTimeoutSeconds, ServiceContribution service, HookConfig prepare,
                                    HookConfig cleanup, String tool, String toolVersion) implements InjectorConfig {

    public static final int DEFAULT_HOOK_TIMEOUT = 120;

    /** 1단계 형식(faults 만). 테스트 픽스처용. */
    public CommandInjectorConfig(Map<FaultKind, Optional<FaultCommandConfig>> faults) {
        this(faults, InjectionPoint.CONTAINER_RUNTIME, "unspecified", VerifyMode.INDEPENDENT, SelfTestMode.INFRA, null,
                DEFAULT_HOOK_TIMEOUT, null, null, null, null, null);
    }

    /** tool·toolVersion 없는 형식. */
    public CommandInjectorConfig(Map<FaultKind, Optional<FaultCommandConfig>> faults, InjectionPoint injectionPoint,
                                 String unit, VerifyMode verifyMode, SelfTestMode selfTest, String selfTestTarget,
                                 int hookTimeoutSeconds, ServiceContribution service, HookConfig prepare,
                                 HookConfig cleanup) {
        this(faults, injectionPoint, unit, verifyMode, selfTest, selfTestTarget, hookTimeoutSeconds, service, prepare,
                cleanup, null, null);
    }
}
