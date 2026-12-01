package com.chaos.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.image.Proc;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-073: 스택 종료 스윕이 라벨·네트워크 모드로 한정해 보조 컨테이너를 지운다(alpine 으로 재현). */
@HarnessSelfTestTag
class HelperSweepSelfTest {

    static final String IMG = "alpine:3.20";
    final List<String> created = new ArrayList<>();

    private String run(String... extra) {
        List<String> argv = new ArrayList<>(List.of("docker", "run", "-d", "--label", "test-run=" + ChaosStack.RUN_ID));
        argv.addAll(List.of(extra));
        argv.addAll(List.of(IMG, "sleep", "300"));
        Proc p = Proc.run(Path.of("."), argv);
        assertThat(p.ok()).as(p.out()).isTrue();
        String id = p.out().strip();
        created.add(id);
        return id;
    }

    private static boolean exists(String id) {
        return Proc.run(Path.of("."), List.of("docker", "inspect", "-f", "{{.Id}}", id)).ok();
    }

    @AfterEach
    void cleanup() {
        for (String id : created) {
            Proc.run(Path.of("."), List.of("docker", "rm", "-f", id));
        }
    }

    @Test
    @DisplayName("REQ-073: chaos.stack 라벨이 같은 컨테이너만 지운다")
    void byStackLabel() {
        String a = run("--label", "chaos.stack=A-" + ChaosStack.RUN_ID);
        String b = run("--label", "chaos.stack=B-" + ChaosStack.RUN_ID);
        HelperSweeper.sweep("A-" + ChaosStack.RUN_ID, List.of(), null);
        assertThat(exists(a)).isFalse();
        assertThat(exists(b)).isTrue();
    }

    @Test
    @DisplayName("REQ-073: tc 이미지 보조 컨테이너는 스택 컨테이너의 netns 에 붙은 것만 지운다")
    void tcImageByNetworkMode() {
        String x = run();
        String y = run();
        String onX = run("--net", "container:" + x);
        String onY = run("--net", "container:" + y);
        String fullX = Proc.run(Path.of("."), List.of("docker", "inspect", "-f", "{{.Id}}", x)).out().strip();
        HelperSweeper.sweep("none-" + ChaosStack.RUN_ID, List.of(fullX), IMG);
        assertThat(exists(onX)).isFalse();
        assertThat(exists(onY)).isTrue();
        assertThat(exists(x)).as("스택 컨테이너 자체는 지우지 않는다").isTrue();
    }

    /** test-run 라벨 없이 Pumba stress 보조 컨테이너를 흉내 낸다(Pumba 가 붙이는 두 라벨만, REQ-153). */
    private String stressHelper(String targetId) {
        Proc p = Proc.run(Path.of("."), List.of("docker", "run", "-d", "--rm",
                "--label", "com.gaiaadm.pumba.kind=stress", "--label", "com.gaiaadm.pumba.target=" + targetId,
                IMG, "sleep", "300"));
        assertThat(p.ok()).as(p.out()).isTrue();
        String id = p.out().strip();
        created.add(id);
        return id;
    }

    @Test
    @DisplayName("REQ-153: 라벨 없는 Pumba stress 보조 컨테이너는 대상이 이 스택 컨테이너인 것만 지운다")
    void stressHelperByPumbaLabels() {
        String x = run();
        String y = run();
        String fullX = Proc.run(Path.of("."), List.of("docker", "inspect", "-f", "{{.Id}}", x)).out().strip();
        String fullY = Proc.run(Path.of("."), List.of("docker", "inspect", "-f", "{{.Id}}", y)).out().strip();
        String onX = stressHelper(fullX);
        String onY = stressHelper(fullY);
        HelperSweeper.sweep("none-" + ChaosStack.RUN_ID, List.of(fullX), null);
        assertThat(exists(onX)).isFalse();
        assertThat(exists(onY)).as("다른 대상의 stress 보조 컨테이너는 남긴다").isTrue();
        assertThat(exists(x)).as("스택 컨테이너 자체는 지우지 않는다").isTrue();
    }

    @Test
    @DisplayName("REQ-073: 종료 훅 정리 함수는 이 실행의 chaos.helper 컨테이너를 지운다")
    void shutdownCleanup() {
        String h = run("--label", "chaos.helper=true");
        String other = run();
        HelperSweeper.sweepRunHelpers(ChaosStack.RUN_ID);
        assertThat(exists(h)).isFalse();
        assertThat(exists(other)).isTrue();
    }

    @Test
    @DisplayName("REQ-153: 종료 훅 정리 함수는 대상이 이 실행의 컨테이너인 Pumba stress 보조 컨테이너도 지운다")
    void shutdownCleanupRemovesStressHelpers() {
        String svc = run();
        String fullSvc = Proc.run(Path.of("."), List.of("docker", "inspect", "-f", "{{.Id}}", svc)).out().strip();
        String onSvc = stressHelper(fullSvc);
        String onForeign = stressHelper("0".repeat(64));
        HelperSweeper.sweepRunHelpers(ChaosStack.RUN_ID);
        assertThat(exists(onSvc)).isFalse();
        assertThat(exists(onForeign)).as("이 실행 밖의 대상을 가진 stress 보조 컨테이너는 남긴다").isTrue();
        assertThat(exists(svc)).as("실행 컨테이너 자체는 지우지 않는다").isTrue();
    }
}
