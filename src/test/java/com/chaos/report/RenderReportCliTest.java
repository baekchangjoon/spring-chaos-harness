package com.chaos.report;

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
class RenderReportCliTest {

    static final Path REPO = Path.of(System.getProperty("user.dir")).toAbsolutePath();

    @TempDir
    Path root;

    @Test
    @DisplayName("REQ-075: gapReport: false 면 gap 리포트와 저널 요약을 쓰지 않는다")
    void gapReportFalseWritesNothing() throws Exception {
        Files.createDirectories(root.resolve("config"));
        Files.createDirectories(root.resolve("docs"));
        Path f = root.resolve("config/c.yaml");
        Files.writeString(f, "report: { cellStore: docs/reports/compare-cells.json, gapReport: false, keepJournals: true }\n"
                + Files.readString(REPO.resolve("config/ci-public.yaml")));
        Files.writeString(root.resolve("docs/resilience-gap-report.md"), "keep");
        HarnessConfig cfg = ConfigLoader.load(f, Map.of(), root);
        RenderReportCli.run(cfg);
        assertThat(root.resolve("docs/resilience-gap-report.md")).hasContent("keep");
        assertThat(root.resolve("docs/injector-journal")).doesNotExist();
    }
}
