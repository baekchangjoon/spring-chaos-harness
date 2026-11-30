package com.chaos.report;

import static com.chaos.report.ReportFixtures.cell;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chaos.plan.ScenarioId;
import com.chaos.support.Unit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Unit
class CellStoreTest {

    @TempDir
    Path dir;

    @Test
    @DisplayName("저장은 원자적이다 — 직렬화 중 실패해도 기존 파일이 그대로이고 임시 파일이 남지 않는다")
    void saveIsAtomic() throws IOException {
        Path out = dir.resolve("gap-cells.json");
        CellStore ok = new CellStore();
        ok.merge(List.of(cell("petclinic", ScenarioId.S1, Verdict.RED, "r1")));
        ok.save(out);
        byte[] before = Files.readAllBytes(out);

        CellStore next = new CellStore();
        next.merge(List.of(cell("petclinic", ScenarioId.S2, Verdict.PASS, "r2")));
        assertThatThrownBy(() -> next.save(out, (stream, cells) -> {
            stream.write("[{\"half".getBytes());
            throw new IOException("boom");
        })).isInstanceOf(IOException.class);

        assertThat(Files.readAllBytes(out)).isEqualTo(before);
        try (Stream<Path> files = Files.list(dir)) {
            assertThat(files.map(p -> p.getFileName().toString())).containsExactly("gap-cells.json");
        }
    }

    @Test
    @DisplayName("임시 파일은 대상과 같은 디렉터리에 만들어진다(ATOMIC_MOVE 가 가능하도록)")
    void tempFileInSameDirectory() throws IOException {
        Path out = dir.resolve("sub/gap-cells.json");
        Path[] seen = new Path[1];
        CellStore s = new CellStore();
        s.save(out, CellStore.JSON_SERIALIZER::write, p -> seen[0] = p);
        assertThat(seen[0]).hasParentRaw(out.getParent());
        assertThat(out).exists();
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("REQ-079: 커밋된 gap 저장소를 load→save 해도 바이트가 같다(attempts·flaky 키 없음)")
    void gapStoreJsonUnchanged(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tmp) throws java.io.IOException {
        java.nio.file.Path src = java.nio.file.Path.of(System.getProperty("user.dir")).resolve("docs/reports/gap-cells.json");
        java.nio.file.Path out = tmp.resolve("g.json");
        CellStore.load(src).save(out);
        org.assertj.core.api.Assertions.assertThat(java.nio.file.Files.readString(out))
                .isEqualTo(java.nio.file.Files.readString(src)).doesNotContain("\"attempts\"").doesNotContain("\"flaky\"");
    }
}
