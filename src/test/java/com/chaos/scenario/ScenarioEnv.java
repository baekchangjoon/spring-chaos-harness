package com.chaos.scenario;

import com.chaos.injector.FaultInjector;
import com.chaos.support.HttpProbe;

/** 시나리오 러너가 쓰는 실행 환경(실제는 {@link StackScenarioEnv}, 단위 테스트는 가짜). */
public interface ScenarioEnv {

    HttpProbe.Result probe(String path, int timeoutSec);

    boolean awaitBaseline(String path, int baselineStatus, int maxSec);

    HttpProbe.PoolResult concurrent(String path, int concurrency, int timeoutSec);

    AutoCloseable holdTableLock(String table) throws Exception;

    FaultInjector injector();

    String imageId();

    String sourceRev();

    /** 원복 실패·baseline 미복귀 등으로 이 스택을 더 쓰지 않는다(호출자가 close). */
    void discard();

    // ---- 3단계 자원 시도(설계 5.3). 기본 구현은 미지원 — 실제 구현은 StackScenarioEnv, 단위 테스트는 가짜 env.

    /** 서비스 컨테이너에 자원 제한을 건다(R1 1코어, R2 1024MiB). */
    default void applyLimit(ResourceLimit limit) {
        throw new UnsupportedOperationException("이 env 는 자원 제한을 지원하지 않는다");
    }

    /** 제한을 원복한다(CPU 쿼터 −1, 메모리 2GiB 완화값). 컨테이너가 멈춰 있으면 먼저 start 한다. 실패면 false. */
    default boolean restoreLimit(ResourceLimit limit) {
        throw new UnsupportedOperationException("이 env 는 자원 제한을 지원하지 않는다");
    }

    /** 서비스 컨테이너 상태(사망 판정용). */
    default ServiceState serviceState() {
        throw new UnsupportedOperationException("이 env 는 서비스 상태 조회를 지원하지 않는다");
    }

    /** 하니스 밖 부하 관측 1회(docker stats). 관측할 수 없으면(시작 직후 "--" 등) empty. */
    default java.util.Optional<Load> observeLoad() {
        throw new UnsupportedOperationException("이 env 는 부하 관측을 지원하지 않는다");
    }
}
