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
}
