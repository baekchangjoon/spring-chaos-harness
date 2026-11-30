package com.chaos.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.Unit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class ToolsLockTest {

    static final Path ROOT = Path.of(System.getProperty("user.dir")).toAbsolutePath();
    static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");

    static List<String> shas(Path f) throws IOException {
        List<String> out = new ArrayList<>();
        Matcher m = SHA.matcher(Files.readString(f));
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    @Test
    @DisplayName("REQ-084: Dockerfile·스크립트의 체크섬·다이제스트는 tools.lock 값과 같고 파일별 최소 개수를 채운다")
    void allPinsMatchLock() throws IOException {
        Map<String, String> lock = ToolsLock.load(ROOT);
        var values = lock.values().stream().map(v -> v.contains("@sha256:") ? v.substring(v.indexOf("@sha256:") + 8) : v)
                .toList();
        List<String> cm4sb = shas(ROOT.resolve("docker/petclinic-cm4sb/Dockerfile"));
        assertThat(cm4sb).hasSize(4).allMatch(values::contains);
        List<String> cbjvm = shas(ROOT.resolve("docker/petclinic-cbjvm/Dockerfile"));
        assertThat(cbjvm).hasSize(3).allMatch(values::contains);
        // 스크립트는 리터럴을 두지 않고 lock 을 읽는다
        try (Stream<Path> s = Files.list(ROOT.resolve("scripts"))) {
            for (Path p : s.filter(p -> p.toString().endsWith(".sh")).toList()) {
                assertThat(shas(p)).as(p + " 의 리터럴 체크섬").isEmpty();
            }
        }
        Path inj = ROOT.resolve("scripts/injectors");
        if (Files.isDirectory(inj)) {
            try (Stream<Path> s = Files.list(inj)) {
                for (Path p : s.toList()) {
                    assertThat(shas(p)).as(p + " 의 리터럴 체크섬").isEmpty();
                }
            }
        }
    }

    @Test
    @DisplayName("REQ-073/084: 스택 스윕이 쓰는 tc 이미지는 tools.lock 의 pumba.tcImage 다")
    void sweepUsesLockedTcImage() {
        assertThat(ToolsLock.pumbaTcImage(ROOT)).isEqualTo(ToolsLock.load(ROOT).get("pumba.tcImage"));
        assertThat(com.chaos.support.ChaosStack.pumbaTcImage()).isEqualTo(ToolsLock.pumbaTcImage(ROOT));
    }
}
