package com.chaos.image;

import com.chaos.config.SourceConfig;
import com.chaos.config.TargetConfig;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 설정의 source 하나를 근거로 대상 이미지를 빌드하고 출처 라벨을 붙인다(REQ-044/045).
 * 라벨: org.opencontainers.image.revision, chaos.dirty, chaos.ref, chaos.dockerfile.sha(하니스 Dockerfile 사용 시).
 */
public final class ImageBuilder {

    public static final String REVISION = "org.opencontainers.image.revision";

    public record BuildResult(String target, Status status, String message) {
        public enum Status { OK, SKIPPED, FAILED }
    }

    private ImageBuilder() {
    }

    public static BuildResult build(TargetConfig t, Path harnessRoot, Map<String, String> extraLabels) {
        SourceConfig src = t.source();
        if (src == null) {
            return new BuildResult(t.name(), BuildResult.Status.SKIPPED, "source 미지정 — 빌드·노후 점검 생략");
        }
        if (!Files.isDirectory(src.dir())) {
            return new BuildResult(t.name(), BuildResult.Status.FAILED, "소스 디렉터리 없음: " + src.dir());
        }
        Path tempCtx = null;
        try {
            GitState git = GitState.of(src.dir());
            List<String> argv = new ArrayList<>(List.of("docker", "build",
                    "--label", REVISION + "=" + git.sha(),
                    "--label", "chaos.dirty=" + git.dirty(),
                    "--label", "chaos.ref=" + git.ref()));
            extraLabels.forEach((k, v) -> argv.addAll(List.of("--label", k + "=" + v)));
            Path ctx;
            if (src.usesHarnessDockerfile()) {
                Path dockerfile = harnessRoot.resolve(src.harnessDockerfile());
                argv.addAll(List.of("--label", "chaos.dockerfile.sha=" + sha256(dockerfile)));
                if (src.jarBuild() != null) {
                    // jar 선빌드는 셸의 JAVA_HOME(예: 11)이 아니라 이 빌드를 돌리는 툴체인 JDK 로 한다.
                    Proc jb = Proc.run(src.dir(), List.of("sh", "-c", src.jarBuild()),
                            Map.of("JAVA_HOME", System.getProperty("java.home")));
                    if (!jb.ok()) {
                        return new BuildResult(t.name(), BuildResult.Status.FAILED, "jar 빌드 실패: " + tail(jb.out()));
                    }
                }
                Path jar = findArtifact(src.dir(), src.artifact());
                ctx = Files.createTempDirectory("chaos-img-");
                tempCtx = ctx;
                Files.copy(jar, ctx.resolve("app.jar"));
                Files.copy(dockerfile, ctx.resolve("Dockerfile"));
            } else {
                ctx = src.dir();
            }
            argv.addAll(List.of("-t", t.image(), ctx.toString()));
            Proc b = Proc.run(null, argv);
            return b.ok()
                    ? new BuildResult(t.name(), BuildResult.Status.OK, t.image() + " @ " + git.sha().substring(0, 7)
                    + (git.dirty() ? " (dirty)" : ""))
                    : new BuildResult(t.name(), BuildResult.Status.FAILED, "docker build 실패: " + tail(b.out()));
        } catch (RuntimeException | IOException e) {
            return new BuildResult(t.name(), BuildResult.Status.FAILED, e.getMessage());
        } finally {
            deleteRecursively(tempCtx);
        }
    }

    /**
     * 변형 이미지 빌드 명령(REQ-082). 멀티스테이지 최종 스테이지는 라벨을 상속하지 않으므로 기본 이미지의 출처 라벨
     * (revision·dirty·ref)을 다시 단다. 컨텍스트는 변형 Dockerfile 이 있는 디렉터리.
     */
    public static List<String> variantBuildArgs(TargetConfig t, String variant, String baseImageId,
                                                Map<String, String> baseLabels, Path harnessRoot) {
        Path df = Path.of(t.variants().get(variant).dockerfile());
        Path dockerfile = df.isAbsolute() ? df : harnessRoot.resolve(df);
        List<String> argv = new ArrayList<>(List.of("docker", "build", "--build-arg", "BASE_IMAGE=" + t.image()));
        for (String k : List.of(REVISION, "chaos.dirty", "chaos.ref")) {
            if (baseLabels.get(k) != null) {
                argv.addAll(List.of("--label", k + "=" + baseLabels.get(k)));
            }
        }
        argv.addAll(List.of("--label", "chaos.variant=" + variant, "--label", "chaos.base.id=" + baseImageId,
                "--label", "chaos.dockerfile.sha=" + sha256(dockerfile),
                "-t", com.chaos.support.VariantImages.resolve(t.image(), variant),
                "-f", dockerfile.toString(), dockerfile.getParent().toString()));
        return argv;
    }

    /** 대상의 변형 이미지를 기본 이미지 다음에 빌드한다. 기본 이미지가 없으면 실패. */
    public static List<BuildResult> buildVariants(TargetConfig t, Path harnessRoot) {
        List<BuildResult> out = new ArrayList<>();
        for (String v : t.variants().keySet()) {
            String name = t.name() + "[" + v + "]";
            try {
                // buildImages 는 Testcontainers 설정 없이 도는 JavaExec 라 docker CLI 로 조회한다(기본 빌드와 같은 경로)
                Proc id = Proc.run(null, List.of("docker", "image", "inspect", "-f", "{{.Id}}", t.image()));
                Proc lj = Proc.run(null, List.of("docker", "image", "inspect", "-f", "{{json .Config.Labels}}", t.image()));
                if (!id.ok() || !lj.ok()) {
                    out.add(new BuildResult(name, BuildResult.Status.FAILED, "기본 이미지 없음: " + t.image()));
                    continue;
                }
                String json = lj.out().strip();
                Map<String, String> labels = "null".equals(json) ? Map.of()
                        : new com.fasterxml.jackson.databind.ObjectMapper().readValue(json,
                        new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() { });
                Proc b = Proc.run(null, variantBuildArgs(t, v, id.out().strip(), labels, harnessRoot));
                out.add(b.ok()
                        ? new BuildResult(name, BuildResult.Status.OK, com.chaos.support.VariantImages.resolve(t.image(), v))
                        : new BuildResult(name, BuildResult.Status.FAILED, "docker build 실패: " + tail(b.out())));
            } catch (RuntimeException | IOException e) {
                out.add(new BuildResult(name, BuildResult.Status.FAILED, e.getMessage()));
            }
        }
        return out;
    }

    private static void deleteRecursively(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException e) {
            System.err.println("임시 빌드 컨텍스트 삭제 실패: " + dir);
        }
    }

    static Path findArtifact(Path dir, String glob) throws IOException {
        if (glob == null) {
            throw new IllegalStateException("하니스 Dockerfile 을 쓰려면 source.artifact 가 필요하다");
        }
        PathMatcher m = FileSystems.getDefault().getPathMatcher("glob:" + glob);
        try (Stream<Path> s = Files.walk(dir, 3)) {
            List<Path> found = s.filter(p -> m.matches(dir.relativize(p)))
                    .filter(p -> !p.getFileName().toString().contains("sources"))
                    .sorted()
                    .toList();
            if (found.isEmpty()) {
                throw new IllegalStateException("산출물을 찾지 못했다: " + dir + "/" + glob);
            }
            if (found.size() > 1) {
                // 임의로 고르면 이미지 내용과 출처 라벨이 어긋날 수 있다
                throw new IllegalStateException("산출물이 여러 개다(정리 후 다시 빌드한다): " + found);
            }
            return found.get(0);
        }
    }

    public static String sha256(Path f) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(f));
            return HexFormat.of().formatHex(d);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String tail(String s) {
        return s.length() <= 400 ? s : s.substring(s.length() - 400);
    }
}
