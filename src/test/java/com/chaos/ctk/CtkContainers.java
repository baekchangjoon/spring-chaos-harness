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
    public static final String[] ENTRYPOINT = {"sh", "-c"};

    private CtkContainers() {
    }

    public static GenericContainer<?> create(Network net, Path experimentsDir, String experimentFile, String image,
                                             String runId) {
        return new GenericContainer<>(DockerImageName.parse(image).asCompatibleSubstituteFor("chaostoolkit/chaostoolkit"))
                .withNetwork(net)
                .withLabel("test-run", runId)
                .withFileSystemBind(experimentsDir.toAbsolutePath().toString(), "/w", BindMode.READ_ONLY)
                // deviated 면 chaos 가 non-zero 로 끝나 one-shot 기동이 실패로 처리되고 컨테이너가 정리된다 —
                // 셸로 감싸 종료 코드를 0 으로 두고(상태는 저널에 있다) 실제 종료 코드는 로그에 남긴다
                .withCreateContainerCmdModifier(cmd -> cmd.withEntrypoint(ENTRYPOINT))
                // withCommand(String) 는 공백으로 쪼갠다 — sh -c 에 스크립트 한 덩어리로 넘기려고 배열 1개로 준다
                .withCommand(new String[]{"chaos --log-file " + LOG + " run --rollback-strategy always --journal-path "
                        + JOURNAL + " /w/" + experimentFile + "; echo chaos-exit=$?"})
                .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(3)));
    }
}
