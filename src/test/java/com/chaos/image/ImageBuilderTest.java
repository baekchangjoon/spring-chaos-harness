package com.chaos.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chaos.support.Unit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Unit
class ImageBuilderTest {

    @TempDir
    Path dir;

    @Test
    @DisplayName("REQ-044: jar 산출물 glob 이 하나만 매치하면 그것을 쓰고, sources jar 는 제외한다")
    void singleArtifact() throws IOException {
        Files.createDirectories(dir.resolve("target"));
        Files.writeString(dir.resolve("target/app-1.jar"), "x");
        Files.writeString(dir.resolve("target/app-1-sources.jar"), "x");
        assertThat(ImageBuilder.findArtifact(dir, "target/app-*.jar")).isEqualTo(dir.resolve("target/app-1.jar"));
    }

    @Test
    @DisplayName("REQ-045: glob 이 여러 jar 에 매치하면 임의로 고르지 않고 목록과 함께 실패한다(출처 라벨과 내용 불일치 방지)")
    void ambiguousArtifactFails() throws IOException {
        Files.createDirectories(dir.resolve("target"));
        Files.writeString(dir.resolve("target/app-1.jar"), "x");
        Files.writeString(dir.resolve("target/app-2.jar"), "x");
        assertThatThrownBy(() -> ImageBuilder.findArtifact(dir, "target/app-*.jar"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("app-1.jar").hasMessageContaining("app-2.jar");
    }
}
