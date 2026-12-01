package com.chaos.scenario;

import com.chaos.image.Proc;
import com.chaos.injector.FaultInjector;
import com.chaos.support.ChaosStack;
import com.chaos.support.HttpProbe;
import com.chaos.support.InstanceFaults;
import java.util.List;
import java.util.Optional;
import org.testcontainers.DockerClientFactory;

/** 실제 스택 위의 시나리오 환경. 자원 시도(3단계 설계 5.3)의 제한·상태·부하 관측은 서비스 컨테이너를 대상으로 한다. */
public final class StackScenarioEnv implements ScenarioEnv {

    private final ChaosStack stack;
    private boolean discarded;

    public StackScenarioEnv(ChaosStack stack) {
        this.stack = stack;
    }

    @Override
    public HttpProbe.Result probe(String path, int timeoutSec) {
        return HttpProbe.probe(stack.baseUri(), path, timeoutSec);
    }

    @Override
    public boolean awaitBaseline(String path, int baselineStatus, int maxSec) {
        return HttpProbe.awaitBaseline(stack.baseUri(), path, baselineStatus, maxSec);
    }

    @Override
    public HttpProbe.PoolResult concurrent(String path, int concurrency, int timeoutSec) {
        return HttpProbe.concurrent(stack.baseUri(), path, concurrency, timeoutSec);
    }

    @Override
    public AutoCloseable holdTableLock(String table) throws Exception {
        return stack.sqlFaults().holdTableLock(table);
    }

    @Override
    public FaultInjector injector() {
        return stack.injector();
    }

    @Override
    public String imageId() {
        return stack.serviceImageId();
    }

    /** 서비스 이미지의 org.opencontainers.image.revision 라벨. 없으면 unknown. */
    @Override
    public String sourceRev() {
        try {
            var labels = DockerClientFactory.instance().client()
                    .inspectImageCmd(stack.serviceImageId()).exec().getConfig().getLabels();
            String rev = labels == null ? null : labels.get("org.opencontainers.image.revision");
            return rev == null || rev.isBlank() ? "unknown" : rev;
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    // ------------------------------------------------------------ 3단계 자원 시도(설계 5.3)

    /** 제한 원복의 메모리 완화값(2GiB, {@link InstanceFaults#restoreMemory()} 와 같다). */
    static final long RELAXED_MEMORY_BYTES = 2L * 1024 * 1024 * 1024;

    /** R1 은 {@code --cpus 1}(throttleCpu(100)), R2 는 {@code --memory 1024m}(swap 같은 값). */
    @Override
    public void applyLimit(ResourceLimit limit) {
        InstanceFaults f = stack.instanceFaults();
        switch (limit) {
            case CPU_1CORE -> f.throttleCpu(100);
            case MEM_1024 -> f.limitMemory(com.chaos.scenario.ResourceBudget.LIMIT_MB);
        }
    }

    /**
     * 제한을 원복한다. 컨테이너가 멈춰 있으면(사망 경로) 먼저 start 한다 — 멈춘 컨테이너에는 docker update 가 거부된다.
     * 원복 뒤 실제 값(CPU 쿼터 −1 / 메모리 2GiB)과 running 을 다시 읽어 확인하고, 다르면 false 다.
     */
    @Override
    public boolean restoreLimit(ResourceLimit limit) {
        InstanceFaults f = stack.instanceFaults();
        if (!f.isRunning()) {
            DockerClientFactory.instance().client().startContainerCmd(serviceId()).exec();
        }
        switch (limit) {
            case CPU_1CORE -> f.restoreCpu();
            case MEM_1024 -> f.restoreMemory();
        }
        var c = DockerClientFactory.instance().client().inspectContainerCmd(serviceId()).exec();
        var host = c.getHostConfig();
        boolean value = switch (limit) {
            case CPU_1CORE -> host.getCpuQuota() != null && host.getCpuQuota() == -1L;
            case MEM_1024 -> host.getMemory() != null && host.getMemory() == RELAXED_MEMORY_BYTES;
        };
        return value && Boolean.TRUE.equals(c.getState().getRunning());
    }

    /** docker inspect 의 State.StartedAt·RestartCount·Running·OOMKilled. */
    @Override
    public ServiceState serviceState() {
        var c = DockerClientFactory.instance().client().inspectContainerCmd(serviceId()).exec();
        var st = c.getState();
        return new ServiceState(String.valueOf(st.getStartedAt()), c.getRestartCount() == null ? 0 : c.getRestartCount(),
                Boolean.TRUE.equals(st.getRunning()), Boolean.TRUE.equals(st.getOOMKilled()));
    }

    /**
     * {@code docker stats --no-stream} 1회(observe-load.sh 와 같은 관측원). 멈춘 컨테이너, CLI 실패, 시작 직후의 "--" 는
     * empty 다 — 호출자가 관측 불가·부하 소실로 처리한다.
     */
    @Override
    public Optional<Load> observeLoad() {
        Proc p = Proc.run(null, List.of("docker", "stats", "--no-stream", "--format", "{{.CPUPerc}}|{{.MemUsage}}",
                serviceId()));
        return parseStats(p.ok(), p.out());
    }

    /** docker stats 출력 한 줄("98.5%|700MiB / 1GiB")을 해석한다. 실패·형식 밖이면 empty. */
    static Optional<Load> parseStats(boolean ok, String out) {
        if (!ok || out == null) {
            return Optional.empty();
        }
        String line = out.strip();
        int bar = line.indexOf('|');
        if (line.contains("\n") || bar < 0) {
            return Optional.empty();
        }
        return Load.parse(line.substring(0, bar), line.substring(bar + 1));
    }

    private String serviceId() {
        return stack.context().containerId("service");
    }

    @Override
    public void discard() {
        discarded = true;
    }

    public boolean discarded() {
        return discarded;
    }
}
