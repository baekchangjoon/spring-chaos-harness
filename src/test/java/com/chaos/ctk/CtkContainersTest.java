package com.chaos.ctk;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.Unit;
import com.chaos.tools.ToolsLock;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;

@Unit
class CtkContainersTest {

    static final Path ROOT = Path.of(System.getProperty("user.dir")).toAbsolutePath();

    @Test
    @DisplayName("REQ-097: CTK 컨테이너는 docker.sock 없이 test-run 라벨·고정 이미지·rollback always 로 실험을 돌린다")
    void noDockerSockAndLabeled() {
        String image = ToolsLock.load(ROOT).get("ctk.image");
        GenericContainer<?> c = CtkContainers.create(null, ROOT.resolve("ctk/experiments"), "s1-toxiproxy-down.json",
                image, "run1");
        assertThat(c.getBinds()).noneMatch(b -> b.getPath().contains("docker.sock"))
                .anyMatch(b -> b.getVolume().getPath().equals("/w"));
        assertThat(c.getLabels()).containsEntry("test-run", "run1").doesNotContainKey("chaos.stack");
        assertThat(c.getDockerImageName()).isEqualTo(image);
        String cmd = String.join(" ", c.getCommandParts());
        assertThat(cmd).contains("run --rollback-strategy always")
                .contains("--journal-path " + CtkContainers.JOURNAL).contains("/w/s1-toxiproxy-down.json");
        // deviated(가설 불충족)면 chaos 가 non-zero 로 끝난다 — 컨테이너 종료 코드는 0 이어야 저널을 꺼낼 수 있다
        assertThat(cmd).contains("; echo chaos-exit=$?");
        assertThat(CtkContainers.ENTRYPOINT).containsExactly("sh", "-c");
    }
}
