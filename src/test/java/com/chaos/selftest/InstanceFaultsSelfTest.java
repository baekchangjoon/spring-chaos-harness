package com.chaos.selftest;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.ChaosStack;
import com.chaos.support.HarnessSelfTestTag;
import com.chaos.support.InstanceFaults;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/** 인스턴스 장애 수단의 정확성 — OOM 등으로 멈춘 컨테이너에서도 원복이 동작해야 한다. */
@HarnessSelfTestTag
class InstanceFaultsSelfTest {

    @Test
    @DisplayName("REQ-016: 컨테이너가 멈춘 뒤에도 restoreMemory 가 예외 없이 상한을 되돌리고 컨테이너를 다시 띄운다")
    void restoreMemoryOnStoppedContainer() {
        try (GenericContainer<?> c = new GenericContainer<>(DockerImageName.parse("alpine:3.20"))
                .withCommand("sleep", "600").withLabel("test-run", ChaosStack.RUN_ID)) {
            c.start();
            InstanceFaults f = InstanceFaults.of(c);
            f.limitMemory(96);
            DockerClientFactory.instance().client().stopContainerCmd(c.getContainerId()).withTimeout(1).exec();
            assertThat(f.isRunning()).isFalse();

            f.restoreMemory();

            assertThat(f.isRunning()).isTrue();
            long mem = DockerClientFactory.instance().client().inspectContainerCmd(c.getContainerId()).exec()
                    .getHostConfig().getMemory();
            assertThat(mem).isEqualTo(2L * 1024 * 1024 * 1024);
        }
    }
}
