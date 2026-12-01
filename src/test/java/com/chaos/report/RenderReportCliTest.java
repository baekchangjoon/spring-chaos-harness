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

    @Test
    @DisplayName("REQ-039: chaosReport 의 마지막 단계는 renderReport 태스크 자체이고(렌더 경로 1개), 같은 입력으로 다시 렌더링해도 결과가 같다")
    void chaosReportFinalEqualsRenderReport() throws Exception {
        String gradle = Files.readString(REPO.resolve("build.gradle"));
        int start = gradle.indexOf("tasks.register('chaosReport', Test)");
        assertThat(start).isNotNegative();
        String block = gradle.substring(start, gradle.indexOf("\n}\n", start));
        assertThat(block).contains("finalizedBy 'renderReport'");
        // RunContext.finish 는 Markdown 을 쓰지 않는다 — 렌더링은 RenderReportCli 한 곳뿐이다
        assertThat(Files.readString(REPO.resolve("src/test/java/com/chaos/report/RunContext.java")))
                .doesNotContain("ReportRenderer").doesNotContain("RenderReportCli");

        Files.createDirectories(root.resolve("config"));
        Files.createDirectories(root.resolve("docs/reports"));
        Path f = root.resolve("config/c.yaml");
        Files.copy(REPO.resolve("config/ci-public.yaml"), f);
        HarnessConfig cfg = ConfigLoader.load(f, Map.of(), root);
        RunContext ctx = RunContext.of("20261130-020202-dddd", "sha", Journal.NOOP, root.resolve("build/chaos"));
        ctx.add(new Cell(ctx.runId(), "toxiproxy", com.chaos.config.Wiring.PROXIED, com.chaos.config.Domain.DB,
                "petclinic", com.chaos.plan.ScenarioId.S1, "S1 down", Verdict.RED, false, false, "무한 hang",
                "img", "rev", "sha", "t"));
        ctx.finish(cfg);
        RenderReportCli.run(cfg);
        String first = Files.readString(root.resolve("docs/resilience-gap-report.md"));
        RenderReportCli.run(cfg);
        assertThat(root.resolve("docs/resilience-gap-report.md")).hasContent(first);
        assertThat(first).contains("20261130-020202-dddd");
    }
}
