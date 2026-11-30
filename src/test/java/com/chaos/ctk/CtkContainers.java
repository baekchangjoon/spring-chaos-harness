package com.chaos.ctk;

import java.nio.file.Path;
import java.time.Duration;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.utility.DockerImageName;

/**
 * Chaos Toolkit 실행 컨테이너(설계 6.8, REQ-097). 스택 네트워크에 붙고 HTTP 로만 다른 도구를 부른다 —
 * docker.sock 을 마운트하지 않는다. 실험 JSON 은 읽기 전용 /w, 저널·로그는 컨테이너 /tmp 에 쓰고 종료 후 꺼낸다.
 */
public final class CtkContainers {

    public static final String JOURNAL = "/tmp/journal.json";
    public static final String LOG = "/tmp/chaostoolkit.log";

    private CtkContainers() {
    }

    public static GenericContainer<?> create(Network net, Path experimentsDir, String experimentFile, String image,
                                             String runId) {
        return new GenericContainer<>(DockerImageName.parse(image).asCompatibleSubstituteFor("chaostoolkit/chaostoolkit"))
                .withNetwork(net)
                .withLabel("test-run", runId)
                .withFileSystemBind(experimentsDir.toAbsolutePath().toString(), "/w", BindMode.READ_ONLY)
                .withCommand("--log-file", LOG, "run", "--rollback-strategy", "always", "--journal-path", JOURNAL,
                        "/w/" + experimentFile)
                .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(3)));
    }
}
