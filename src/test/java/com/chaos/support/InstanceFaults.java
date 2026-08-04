package com.chaos.support;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;

/**
 * 서비스 인스턴스 자체의 장애를 컨테이너 레벨로 근사한다(EC2 인스턴스 장애의 로컬 대응물).
 *
 * <p><b>한계(정직하게)</b>: 이것은 진짜 EC2 장애가 아니다. 프로세스 프리즈·급사·재기동은
 * 재현하지만 AZ 단절, 인스턴스 retirement, EBS 성능 저하는 재현하지 못한다. 그 수준이
 * 필요하면 AWS FIS 가 필요하며 이 하니스의 범위 밖이다.
 *
 * <ul>
 *   <li>{@link #freeze()} — SIGSTOP 상당. 프로세스가 살아 있지만 응답하지 않는 상태
 *       (긴 STW GC·CPU steal·하이퍼바이저 정지 근사). 헬스체크는 타임아웃난다.</li>
 *   <li>{@link #kill()} — SIGKILL. 정상 종료 절차 없는 급사(인스턴스 급정지 근사).</li>
 *   <li>{@link #restart()} — 재기동(자동 복구·ASG 교체 근사).</li>
 * </ul>
 */
public class InstanceFaults {

    private final GenericContainer<?> container;

    InstanceFaults(GenericContainer<?> container) {
        this.container = container;
    }

    /** 프로세스 프리즈(SIGSTOP 상당). {@link #unfreeze()} 로만 회복된다. */
    public void freeze() {
        DockerClientFactory.instance().client()
                .pauseContainerCmd(containerId()).exec();
    }

    /** 프리즈 해제. */
    public void unfreeze() {
        DockerClientFactory.instance().client()
                .unpauseContainerCmd(containerId()).exec();
    }

    /** 급사(SIGKILL) — graceful shutdown 없음. */
    public void kill() {
        DockerClientFactory.instance().client()
                .killContainerCmd(containerId()).withSignal("SIGKILL").exec();
    }

    /** 재기동(복구 경로). */
    public void restart() {
        DockerClientFactory.instance().client()
                .restartContainerCmd(containerId()).exec();
    }

    /** 컨테이너가 현재 running 상태인가. */
    public boolean isRunning() {
        return Boolean.TRUE.equals(DockerClientFactory.instance().client()
                .inspectContainerCmd(containerId()).exec().getState().getRunning());
    }

    /** 컨테이너가 현재 paused(프리즈) 상태인가. */
    public boolean isPaused() {
        return Boolean.TRUE.equals(DockerClientFactory.instance().client()
                .inspectContainerCmd(containerId()).exec().getState().getPaused());
    }

    private String containerId() {
        return container.getContainerId();
    }
}
