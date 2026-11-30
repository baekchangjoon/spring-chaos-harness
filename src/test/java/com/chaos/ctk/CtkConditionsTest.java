package com.chaos.ctk;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.ConfigLoader;
import com.chaos.config.HarnessConfig;
import com.chaos.support.Unit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Unit
class CtkConditionsTest {

    static final Path REPO = Path.of(System.getProperty("user.dir")).toAbsolutePath();

    @TempDir
    Path tmp;

    @Test
    @DisplayName("REQ-098: cm4sb 주입기·변형이 없는 설정이면 CTK 를 돌리지 않고 실행 디렉터리에 사유만 남긴다")
    void skipWritesReasonOnly() throws Exception {
        HarnessConfig pub = ConfigLoader.load(REPO.resolve("config/ci-public.yaml"), Map.of(), REPO);
        assertThat(CtkConditions.applies(pub)).isFalse();
        assertThat(CtkConditions.reason(pub)).contains("cm4sb");
        Path runDir = tmp.resolve("run");
        CtkConditions.recordSkip(runDir, CtkConditions.reason(pub));
        assertThat(runDir.resolve("ctk/skipped.txt")).content().contains("cm4sb");
        try (var s = Files.list(runDir)) {
            assertThat(s.map(p -> p.getFileName().toString())).containsExactly("ctk");
        }
    }
}
