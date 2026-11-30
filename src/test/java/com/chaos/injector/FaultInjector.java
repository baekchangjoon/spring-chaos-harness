package com.chaos.injector;

import com.chaos.support.Dependency;
import java.util.Set;

/**
 * 장애 주입기 SPI(설계 5.3). 판정은 주입기와 무관하다 — 주입기는 장애를 걸고·확인하고·원복할 뿐이다.
 */
public interface FaultInjector extends AutoCloseable {

    String name();

    InjectionPoint injectionPoint();

    /** 주입 단위(패킷, 쿼리, 메서드 호출 등). 비교 매트릭스 표기용. */
    default String unit() {
        return "unspecified";
    }

    /** 주입 확인 방식. */
    default VerifyMode verifyMode() {
        return VerifyMode.INDEPENDENT;
    }

    /** 스택 기동 후 준비(prepare)가 실패했으면 그 사유. 실패해도 스택 기동은 계속된다. */
    default java.util.Optional<String> prepareFailure() {
        return java.util.Optional.empty();
    }

    Set<FaultKind> supported(Dependency dep);

    /** 스택 기동 전 기여(사이드카·env·cap·마운트). */
    default void customize(StackSpec spec) {
    }

    /** 스택 기동 후 준비(프록시 핸들 확보, 에이전트 attach 등). */
    default void onStackStarted(StackContext ctx) {
    }

    /** 미지원 종류면 {@link UnsupportedFaultException}. */
    FaultHandle inject(FaultSpec spec);

    /** 시나리오 경계에서 주입 잔존이 없는가(INACTIVE = 깨끗함). */
    Verification verifyClean(Dependency dep);

    @Override
    default void close() {
    }
}
