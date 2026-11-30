package com.chaos.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.ReportConfig;
import com.chaos.support.Unit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Unit
class RunMetaIoTest {

    @TempDir
    Path bc;

    void run(String id, String store) throws Exception {
        Path d = bc.resolve(id);
        RunMetaIo.write(d, new RunMeta(id, "c", "s", List.of(), store));
        Files.writeString(d.resolve("cells.jsonl"), "");
    }

    @Test
    @DisplayName("REQ-075: 실행 디렉터리는 현재 설정의 cellStore 와 같은 것 중 최신을 고른다")
    void latestRunDirMatchesCellStore() throws Exception {
        run("20261130-010000-aaaa", ReportConfig.GAP_STORE);
        run("20261130-020000-bbbb", "docs/reports/compare-cells.json");
        assertThat(RunMetaIo.latestReportDir(bc, ReportConfig.GAP_STORE)).hasValue(bc.resolve("20261130-010000-aaaa"));
        assertThat(RunMetaIo.latestReportDir(bc, "docs/reports/compare-cells.json"))
                .hasValue(bc.resolve("20261130-020000-bbbb"));
    }

    @Test
    @DisplayName("REQ-075: cellStore 가 없는 이전 meta.json 은 gap 저장소로 본다")
    void missingCellStoreTreatedAsGap() throws Exception {
        Path d = bc.resolve("20261130-030000-cccc");
        Files.createDirectories(d);
        Files.writeString(d.resolve("meta.json"), "{\"runId\":\"20261130-030000-cccc\",\"configPath\":\"c\",\"harnessSha\":\"s\",\"skipped\":[]}");
        Files.writeString(d.resolve("cells.jsonl"), "");
        assertThat(RunMetaIo.latestReportDir(bc, ReportConfig.GAP_STORE)).hasValue(d);
        assertThat(RunMetaIo.latestReportDir(bc, "docs/reports/compare-cells.json")).isEmpty();
    }
}
