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

    public static InstanceFaults of(GenericContainer<?> container) {
        return new InstanceFaults(container);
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

    /**
     * CPU 압박: cgroup CPU 쿼터를 낮춰 가용 CPU 를 제한한다(CPU steal·과밀 호스트 근사).
     *
     * @param percentOfOneCore 1코어 대비 허용 비율(예: 5 → 0.05 코어)
     */
    public void throttleCpu(int percentOfOneCore) {
        long period = 100_000L;
        DockerClientFactory.instance().client()
                .updateContainerCmd(containerId())
                .withCpuPeriod((int) period)
                .withCpuQuota((int) (period * percentOfOneCore / 100))
                .exec();
    }

    /** CPU 쿼터 해제(무제한 복귀). */
    public void restoreCpu() {
        DockerClientFactory.instance().client()
                .updateContainerCmd(containerId())
                .withCpuQuota(-1)
                .exec();
    }

    /**
     * 메모리 압박: cgroup 메모리 상한을 낮춘다. JVM 사용량을 밑돌면 컨테이너가 OOM-kill 된다
     * (인스턴스 메모리 부족 근사). 되돌리려면 {@link #restoreMemory()}.
     *
     * @param megabytes 메모리 상한(MB)
     */
    public void limitMemory(long megabytes) {
        long bytes = megabytes * 1024 * 1024;
        DockerClientFactory.instance().client()
                .updateContainerCmd(containerId())
                .withMemory(bytes)
                .withMemorySwap(bytes) // swap 까지 같은 값 → 스왑으로 회피 불가
                .exec();
    }

    /** 압박 해제 시 되돌릴 넉넉한 메모리 상한(2GB). */
    private static final long RELAXED_MEMORY_BYTES = 2L * 1024 * 1024 * 1024;

    /**
     * 메모리 상한을 넉넉한 값(2GB)으로 되돌린다.
     *
     * <p>Docker update API 에서 {@code memory=0} 은 "무제한"이 아니라 <b>"변경 없음"</b> 이라
     * 실측상 96MB 제한이 그대로 남고, 그 상태로 재기동하면 JVM 이 부팅 중 다시 OOM 되어
     * 영원히 살아나지 못한다(거짓 red 의 원인이었다). 그래서 양수 값으로 명시 복원한다.
     */
    public void restoreMemory() {
        // OOM 으로 이미 멈춘 컨테이너에는 docker update 가 거부된다(실측: "cannot update a stopped container").
        // 먼저 기동하고 곧바로 상한을 올린다 — JVM 이 96MB 를 넘기기 전에 update 가 끝난다.
        if (!isRunning()) {
            DockerClientFactory.instance().client().startContainerCmd(containerId()).exec();
        }
        DockerClientFactory.instance().client()
                .updateContainerCmd(containerId())
                .withMemory(RELAXED_MEMORY_BYTES)
                .withMemorySwap(RELAXED_MEMORY_BYTES)
                .exec();
    }

    /** 컨테이너가 OOM 으로 종료됐는가. */
    public boolean wasOomKilled() {
        var state = DockerClientFactory.instance().client()
                .inspectContainerCmd(containerId()).exec().getState();
        return Boolean.TRUE.equals(state.getOOMKilled());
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
