package com.chaos.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chaos.support.Unit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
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

    @Test
    @DisplayName("REQ-082: 변형 빌드 명령은 BASE_IMAGE 인자와 기본 이미지 출처 라벨·변형 라벨을 다시 단다")
    void variantBuildRelabels() throws IOException {
        Path df = Files.createDirectories(dir.resolve("docker/petclinic-cm4sb")).resolve("Dockerfile");
        Files.writeString(df, "FROM x\n");
        com.chaos.config.TargetConfig t = new com.chaos.config.TargetConfig("petclinic", "chaos-petclinic:local", 8080,
                "mysql", "/h", "/b", "/s", new com.chaos.config.DbConfig(com.chaos.support.DbKind.MYSQL, "s", null),
                Map.of(), com.chaos.config.Dependencies.NONE, null, null, com.chaos.config.Visibility.PUBLIC,
                Map.of("cm4sb", new com.chaos.config.VariantConfig("docker/petclinic-cm4sb/Dockerfile")));
        List<String> argv = ImageBuilder.variantBuildArgs(t, "cm4sb", "sha256:base",
                Map.of(ImageBuilder.REVISION, "abc", "chaos.dirty", "false", "chaos.ref", "main", "test-run", "x"), dir);
        String joined = String.join(" ", argv);
        assertThat(argv).startsWith("docker", "build");
        assertThat(joined).contains("--build-arg BASE_IMAGE=chaos-petclinic:local")
                .contains("--label " + ImageBuilder.REVISION + "=abc").contains("--label chaos.dirty=false")
                .contains("--label chaos.ref=main").contains("--label chaos.variant=cm4sb")
                .contains("--label chaos.base.id=sha256:base")
                .contains("--label chaos.dockerfile.sha=" + ImageBuilder.sha256(df))
                .contains("-t chaos-petclinic-cm4sb:local").doesNotContain("test-run");
        assertThat(argv.get(argv.size() - 1)).isEqualTo(df.getParent().toString());
    }
}
