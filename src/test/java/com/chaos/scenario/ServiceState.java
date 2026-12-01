package com.chaos.scenario;

/**
 * 서비스 컨테이너 상태(`docker inspect` State 의 일부, 3단계 설계 5.3). 사망 판정은 {@link #diedSince} 만 쓴다 —
 * OOMKilled 는 stressor 만 OOM-kill 돼도 true 가 되고 재시작 전까지 남으므로 사망 기준이 아니다(REQ-121).
 */
public record ServiceState(String startedAt, int restartCount, boolean running, boolean oomKilled) {

    /** 시도 시작 상태 대비 멈췄거나 재시작(StartedAt·RestartCount 변화)됐으면 사망이다. */
    public boolean diedSince(ServiceState start) {
        return !running || !startedAt.equals(start.startedAt) || restartCount != start.restartCount;
    }
}
