package com.chaos.scenario;

import com.chaos.injector.FaultInjector;
import com.chaos.support.ChaosStack;
import com.chaos.support.HttpProbe;
import org.testcontainers.DockerClientFactory;

/** 실제 스택 위의 시나리오 환경. */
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

    @Override
    public void discard() {
        discarded = true;
    }

    public boolean discarded() {
        return discarded;
    }
}
