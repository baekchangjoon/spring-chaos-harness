package com.chaos.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chaos.config.DbConfig;
import com.chaos.config.Dependencies;
import com.chaos.config.SourceConfig;
import com.chaos.config.TargetConfig;
import com.chaos.config.Visibility;
import com.chaos.support.ChaosStack;
import com.chaos.support.DbKind;
import com.chaos.support.HarnessSelfTestTag;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

/** REQ-045/046: 빌드 이미지의 출처 라벨과 노후 사유 6가지. 임시 git 저장소 + test-run 라벨 이미지. */
@HarnessSelfTestTag
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ImageFreshnessTest {

    static final Map<String, String> LABEL = Map.of("test-run", ChaosStack.RUN_ID);
    static final AtomicInteger SEQ = new AtomicInteger();

    @TempDir
    Path tmp;

    private static void sh(Path dir, String... argv) {
        Proc p = Proc.run(dir, List.of(argv));
        assertThat(p.ok()).as(String.join(" ", argv) + " → " + p.out()).isTrue();
    }

    /** 커밋 1개짜리 git 저장소(Dockerfile 포함). */
    private Path repo() throws IOException {
        Path r = Files.createDirectories(tmp.resolve("repo" + SEQ.incrementAndGet()));
        Files.writeString(r.resolve("Dockerfile"), "FROM alpine:3.20\nCOPY . /src\n");
        Files.writeString(r.resolve("a.txt"), "1");
        sh(r, "git", "init", "-q", "-b", "main");
        sh(r, "git", "-c", "user.email=t@t", "-c", "user.name=t", "add", ".");
        sh(r, "git", "-c", "user.email=t@t", "-c", "user.name=t", "commit", "-qm", "init");
        return r;
    }

    private static TargetConfig target(Path dir, String ref, String build, String jarBuild, String artifact) {
        return new TargetConfig("t", "chaos-freshness-" + ChaosStack.RUN_ID + "-" + SEQ.incrementAndGet() + ":test",
                1, "p", "/h", "/b", "/s", new DbConfig(DbKind.MYSQL, "s", null), Map.of(), Dependencies.NONE, null,
                dir == null ? null : new SourceConfig(dir, ref, build, jarBuild, artifact), Visibility.PUBLIC);
    }

    private static TargetConfig dockerBuild(Path dir, String ref) {
        return target(dir, ref, "docker-build", null, null);
    }

    private void build(TargetConfig t) {
        assertThat(ImageBuilder.build(t, tmp, LABEL).status()).isEqualTo(ImageBuilder.BuildResult.Status.OK);
    }

    @Test
    @DisplayName("REQ-045: 빌드한 이미지에 revision·dirty·ref 라벨이 붙는다")
    void builtImageHasLabels() throws IOException {
        Path r = repo();
        TargetConfig t = dockerBuild(r, null);
        build(t);
        Map<String, String> l = ImageFreshness.labels(t.image());
        assertThat(l).containsEntry(ImageBuilder.REVISION, GitState.of(r).sha())
                .containsEntry("chaos.dirty", "false").containsEntry("chaos.ref", "main");
        assertThat(ImageFreshness.check(t, tmp).stale()).isFalse();
    }

    @Test
    @DisplayName("REQ-046: 라벨 없음")
    void staleWhenNoLabels() throws IOException {
        Path r = repo();
        TargetConfig t = dockerBuild(r, null);
        sh(r, "docker", "build", "-q", "--label", "test-run=" + ChaosStack.RUN_ID, "-t", t.image(), r.toString());
        assertThat(ImageFreshness.check(t, tmp).reasons()).anyMatch(x -> x.contains("라벨 없음"));
    }

    @Test
    @DisplayName("REQ-046: revision ≠ HEAD")
    void staleWhenNewCommit() throws IOException {
        Path r = repo();
        TargetConfig t = dockerBuild(r, null);
        build(t);
        Files.writeString(r.resolve("a.txt"), "2");
        sh(r, "git", "-c", "user.email=t@t", "-c", "user.name=t", "commit", "-qam", "next");
        assertThat(ImageFreshness.check(t, tmp).reasons()).anyMatch(x -> x.contains("HEAD"));
    }

    @Test
    @DisplayName("REQ-046: source.ref 불일치")
    void staleWhenRefMismatch() throws IOException {
        Path r = repo();
        TargetConfig t = dockerBuild(r, "release");
        build(t);
        assertThat(ImageFreshness.check(t, tmp).reasons()).anyMatch(x -> x.contains("ref 불일치"));
    }

    @Test
    @DisplayName("REQ-046: chaos.dirty=true 로 빌드된 이미지")
    void staleWhenBuiltDirty() throws IOException {
        Path r = repo();
        TargetConfig t = dockerBuild(r, null);
        Files.writeString(r.resolve("a.txt"), "dirty");
        build(t);
        sh(r, "git", "checkout", "-q", "--", "a.txt");
        List<String> reasons = ImageFreshness.check(t, tmp).reasons();
        assertThat(reasons).anyMatch(x -> x.contains("chaos.dirty=true")).noneMatch(x -> x.contains("현재 작업트리"));
    }

    @Test
    @DisplayName("REQ-046: 현재 작업트리 dirty(추적 파일). untracked 는 dirty 가 아니다")
    void staleWhenWorktreeDirty() throws IOException {
        Path r = repo();
        TargetConfig t = dockerBuild(r, null);
        build(t);
        Files.writeString(r.resolve("untracked.txt"), "x");
        assertThat(ImageFreshness.check(t, tmp).stale()).as("untracked 만으로는 노후 아님").isFalse();
        Files.writeString(r.resolve("a.txt"), "changed");
        assertThat(ImageFreshness.check(t, tmp).reasons()).anyMatch(x -> x.contains("현재 작업트리 dirty"));
    }

    @Test
    @DisplayName("REQ-046: 하니스 Dockerfile 해시 불일치")
    void staleWhenHarnessDockerfileChanged() throws IOException {
        Path r = repo();
        Path df = Files.createDirectories(tmp.resolve("docker/test")).resolve("Dockerfile");
        Files.writeString(df, "FROM alpine:3.20\nCOPY app.jar /app.jar\n");
        TargetConfig t = target(r, null, "dockerfile:docker/test/Dockerfile",
                "mkdir -p target && echo x > target/app-1.jar", "target/app-*.jar");
        build(t);
        assertThat(ImageFreshness.labels(t.image())).as("라벨 값은 빌드에 쓴 Dockerfile 의 sha256")
                .containsEntry("chaos.dockerfile.sha", ImageBuilder.sha256(df));
        assertThat(ImageFreshness.check(t, tmp).stale()).isFalse();
        Files.writeString(df, "FROM alpine:3.20\nCOPY app.jar /opt/app.jar\n");
        assertThat(ImageFreshness.check(t, tmp).reasons()).anyMatch(x -> x.contains("Dockerfile 해시"));
    }

    @Test
    @DisplayName("REQ-046: 이미지가 없으면 '라벨 없음'이 아니라 '이미지 없음'으로 보고한다")
    void missingImageReported() throws IOException {
        TargetConfig t = dockerBuild(repo(), null);
        assertThat(ImageFreshness.check(t, tmp).reasons()).anyMatch(x -> x.contains("이미지 없음"))
                .noneMatch(x -> x.contains("라벨 없음"));
    }

    @Test
    @DisplayName("REQ-044: 하니스 Dockerfile 빌드의 임시 컨텍스트 디렉터리는 빌드 후 지워진다")
    void tempBuildContextRemoved() throws IOException {
        Path r = repo();
        Path df = Files.createDirectories(tmp.resolve("docker/ctx")).resolve("Dockerfile");
        Files.writeString(df, "FROM alpine:3.20\nCOPY app.jar /app.jar\n");
        TargetConfig t = target(r, null, "dockerfile:docker/ctx/Dockerfile",
                "mkdir -p target && echo x > target/app-1.jar", "target/app-*.jar");
        java.util.function.Supplier<Long> count = () -> {
            try (var s = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
                return s.filter(p -> p.getFileName().toString().startsWith("chaos-img-")).count();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };
        long before = count.get();
        build(t);
        assertThat(count.get()).isEqualTo(before);
    }

    @Test
    @DisplayName("REQ-046: 기본은 경고, strict 면 실패")
    void strictFailsWarnOtherwise() {
        ImageFreshness.Report stale = new ImageFreshness.Report("t", List.of("라벨 없음"), false);
        assertThatCode(() -> ImageFreshness.enforce(stale, false)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageFreshness.enforce(stale, true)).isInstanceOf(AssertionError.class)
                .hasMessageContaining("라벨 없음");
    }

    @Test
    @DisplayName("REQ-045: detached HEAD 에서 빌드하면 chaos.ref=detached 라벨이 붙는다")
    void detachedRefLabel() throws IOException {
        Path r = repo();
        sh(r, "git", "checkout", "-q", "--detach");
        TargetConfig t = dockerBuild(r, null);
        build(t);
        assertThat(ImageFreshness.labels(t.image())).containsEntry("chaos.ref", "detached");
    }

    @Test
    @DisplayName("REQ-046: source.dir 을 설정했는데 디렉터리가 없으면 생략이 아니라 노후(strict 면 실패)")
    void missingSourceDirIsStaleNotSkipped() {
        ImageFreshness.Report r = ImageFreshness.check(dockerBuild(tmp.resolve("no-such-dir"), null), tmp);
        assertThat(r.skipped()).isFalse();
        assertThat(r.reasons()).anyMatch(x -> x.contains("소스 디렉터리 없음"));
        assertThatThrownBy(() -> ImageFreshness.enforce(r, true)).isInstanceOf(AssertionError.class);
    }

    @Test
    @DisplayName("REQ-046: source 미지정이면 점검을 생략한다")
    void skipsWhenNoSourceDir() {
        ImageFreshness.Report r = ImageFreshness.check(target(null, null, null, null, null), tmp);
        assertThat(r.skipped()).isTrue();
        assertThat(r.stale()).isFalse();
    }

    @AfterAll
    void removeTestImages() {
        Proc ids = Proc.run(null, List.of("docker", "images", "-q", "--filter", "label=test-run=" + ChaosStack.RUN_ID));
        for (String id : ids.out().split("\\s+")) {
            if (!id.isBlank()) {
                Proc.run(null, List.of("docker", "rmi", "-f", id));
            }
        }
        assertThat(Proc.run(null, List.of("docker", "images", "-q", "--filter",
                "label=test-run=" + ChaosStack.RUN_ID)).out()).as("테스트 이미지 잔존").isEmpty();
    }

    @Test
    @DisplayName("REQ-083: 변형 이미지의 chaos.base.id 가 현재 기본 이미지 ID 와 다르면 '기본 이미지 바뀜'으로 stale")
    void variantStaleWhenBaseChanged() throws IOException {
        Path r = repo();
        TargetConfig base = dockerBuild(r, null);
        build(base);
        Path vdir = Files.createDirectories(tmp.resolve("variant" + SEQ.incrementAndGet()));
        Files.writeString(vdir.resolve("Dockerfile"), "FROM alpine:3.20\n");
        TargetConfig t = new TargetConfig(base.name(), base.image(), base.port(), base.profile(), base.health(),
                base.baseline(), base.stimulus(), base.db(), base.env(), base.dependencies(), base.kafkaChain(),
                base.source(), base.visibility(), Map.of("v", new com.chaos.config.VariantConfig(vdir.resolve("Dockerfile").toString())));
        String variantImage = com.chaos.support.VariantImages.resolve(t.image(), "v");
        Map<String, String> baseLabels = ImageFreshness.labels(t.image());
        sh(vdir, "docker", "build", "-q", "--label", "test-run=" + ChaosStack.RUN_ID,
                "--label", ImageBuilder.REVISION + "=" + baseLabels.get(ImageBuilder.REVISION),
                "--label", "chaos.dirty=false", "--label", "chaos.ref=main", "--label", "chaos.variant=v",
                "--label", "chaos.base.id=sha256:dead",
                "--label", "chaos.dockerfile.sha=" + ImageBuilder.sha256(vdir.resolve("Dockerfile")),
                "-t", variantImage, vdir.toString());
        assertThat(ImageFreshness.checkVariant(t, "v", tmp).reasons()).anyMatch(x -> x.contains("기본 이미지 바뀜"));
        TargetConfig missing = new TargetConfig(t.name(), t.image(), t.port(), t.profile(), t.health(), t.baseline(),
                t.stimulus(), t.db(), t.env(), t.dependencies(), t.kafkaChain(), t.source(), t.visibility(),
                Map.of("w", new com.chaos.config.VariantConfig(vdir.resolve("Dockerfile").toString())));
        assertThat(ImageFreshness.checkVariant(missing, "w", tmp).reasons()).anyMatch(x -> x.contains("이미지 없음"));
    }

    @Test
    @DisplayName("REQ-083: 변형 Dockerfile 이 바뀌면 '(변형)' Dockerfile 해시 불일치로 stale, 같으면 그 사유가 없다")
    void variantStaleWhenVariantDockerfileChanged() throws IOException {
        Path r = repo();
        TargetConfig base = dockerBuild(r, null);
        build(base);
        Path vdir = Files.createDirectories(tmp.resolve("variant" + SEQ.incrementAndGet()));
        Path vdf = vdir.resolve("Dockerfile");
        Files.writeString(vdf, "ARG BASE_IMAGE\nFROM ${BASE_IMAGE}\n");
        TargetConfig t = new TargetConfig(base.name(), base.image(), base.port(), base.profile(), base.health(),
                base.baseline(), base.stimulus(), base.db(), base.env(), base.dependencies(), base.kafkaChain(),
                base.source(), base.visibility(), Map.of("v", new com.chaos.config.VariantConfig(vdf.toString())));
        List<ImageBuilder.BuildResult> built = ImageBuilder.buildVariants(t, tmp);
        assertThat(built).singleElement().satisfies(b -> assertThat(b.status()).as(b.message())
                .isEqualTo(ImageBuilder.BuildResult.Status.OK));
        String variantImage = com.chaos.support.VariantImages.resolve(t.image(), "v");
        try {
            assertThat(ImageFreshness.labels(variantImage)).containsEntry("chaos.dockerfile.sha", ImageBuilder.sha256(vdf));
            assertThat(ImageFreshness.checkVariant(t, "v", tmp).stale()).as("방금 빌드한 변형").isFalse();
            Files.writeString(vdf, "ARG BASE_IMAGE\nFROM ${BASE_IMAGE}\nRUN true\n");
            assertThat(ImageFreshness.checkVariant(t, "v", tmp).reasons()).contains("Dockerfile 해시 불일치(변형)");
        } finally {
            // buildVariants 는 test-run 라벨을 다시 달지 않으므로(REQ-082) 이 이미지는 직접 지운다
            Proc.run(null, List.of("docker", "rmi", "-f", variantImage));
        }
    }
}
