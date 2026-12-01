package com.chaos.image;

import com.chaos.config.SourceConfig;
import com.chaos.config.TargetConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.testcontainers.DockerClientFactory;

/**
 * 이미지 노후 판정(REQ-046). 사유 6가지: 라벨 없음, revision≠HEAD, ref 불일치(detached 포함),
 * chaos.dirty=true, 현재 작업트리 dirty, Dockerfile 해시 불일치. 그 밖에 이미지 없음·설정한 source.dir 없음도
 * 노후로 본다. 기본은 경고, strict 면 실패.
 */
public final class ImageFreshness {

    public record Report(String target, List<String> reasons, boolean skipped) {
        public boolean stale() {
            return !reasons.isEmpty();
        }
    }

    private ImageFreshness() {
    }

    public static Report check(TargetConfig t, Path harnessRoot) {
        SourceConfig src = t.source();
        if (src == null) {
            System.out.println("[freshness] " + t.name() + ": source 미지정으로 점검 생략");
            return new Report(t.name(), List.of(), true);
        }
        if (!Files.isDirectory(src.dir())) {
            // 설정했는데 없으면 출처를 확인할 수 없다 — 생략으로 넘기지 않는다(strict 면 실패, 아니면 경고)
            return new Report(t.name(), List.of("소스 디렉터리 없음: " + src.dir()), false);
        }
        List<String> reasons = new ArrayList<>();
        Map<String, String> labels;
        try {
            labels = labels(t.image());
        } catch (com.github.dockerjava.api.exception.NotFoundException e) {
            reasons.add("이미지 없음: " + t.image() + " (buildImages 를 먼저 실행한다)");
            return new Report(t.name(), reasons, false);
        }
        String rev = labels.get(ImageBuilder.REVISION);
        if (rev == null) {
            reasons.add("라벨 없음(buildImages 로 빌드하지 않은 이미지)");
            return new Report(t.name(), reasons, false);
        }
        GitState git = GitState.of(src.dir());
        if (!rev.equals(git.sha())) {
            reasons.add("revision " + rev.substring(0, Math.min(7, rev.length())) + " ≠ 현재 HEAD " + git.sha().substring(0, 7));
        }
        if (src.ref() != null && !src.ref().equals(git.ref())) {
            reasons.add("ref 불일치: 기대 " + src.ref() + ", 현재 " + git.ref());
        }
        if ("true".equals(labels.get("chaos.dirty"))) {
            reasons.add("chaos.dirty=true(변경 중인 작업트리에서 빌드됨)");
        }
        if (git.dirty()) {
            reasons.add("현재 작업트리 dirty(추적 파일 변경)");
        }
        if (src.usesHarnessDockerfile()) {
            String now = ImageBuilder.sha256(harnessRoot.resolve(src.harnessDockerfile()));
            if (!now.equals(labels.get("chaos.dockerfile.sha"))) {
                reasons.add("Dockerfile 해시 불일치");
            }
        }
        return new Report(t.name(), reasons, false);
    }

    /**
     * 변형 이미지 노후(REQ-083): 기본 이미지 사유를 그대로 물려받고, 변형 이미지 없음 · 기본 이미지 바뀜
     * (chaos.base.id ≠ 현재 기본 이미지 ID) · 변형 Dockerfile 해시 불일치를 더한다.
     */
    public static Report checkVariant(TargetConfig t, String variant, Path harnessRoot) {
        String image = com.chaos.support.VariantImages.resolve(t.image(), variant);
        String label = t.name() + "[" + variant + "]";
        com.chaos.config.VariantConfig vc = t.variants().get(variant);
        if (vc == null) {
            return new Report(label, List.of("변형 정의 없음: variants." + variant), false);
        }
        Map<String, String> labels;
        try {
            labels = labels(image);
        } catch (com.github.dockerjava.api.exception.NotFoundException e) {
            return new Report(label, List.of("이미지 없음: " + image + " (buildImages 를 먼저 실행한다)"), false);
        }
        List<String> reasons = new ArrayList<>();
        Report base = check(t, harnessRoot);
        reasons.addAll(base.reasons());
        try {
            String baseId = DockerClientFactory.instance().client().inspectImageCmd(t.image()).exec().getId();
            if (!baseId.equals(labels.get("chaos.base.id"))) {
                reasons.add("기본 이미지 바뀜(변형을 다시 빌드한다)");
            }
        } catch (com.github.dockerjava.api.exception.NotFoundException e) {
            reasons.add("기본 이미지 없음: " + t.image());
        }
        Path df = Path.of(vc.dockerfile());
        String now = ImageBuilder.sha256(df.isAbsolute() ? df : harnessRoot.resolve(df));
        if (!now.equals(labels.get("chaos.dockerfile.sha"))) {
            reasons.add("Dockerfile 해시 불일치(변형)");
        }
        return new Report(label, reasons, false);
    }

    /** strict 면 AssertionError, 아니면 경고만 출력한다. */
    public static void enforce(Report r, boolean strict) {
        if (!r.stale()) {
            return;
        }
        String msg = "[freshness] " + r.target() + " 이미지 노후: " + String.join("; ", r.reasons());
        if (strict) {
            throw new AssertionError(msg + " (-Pchaos.strictImages=true)");
        }
        System.err.println("경고 " + msg);
    }

    public static boolean strictFromSystem() {
        return Boolean.parseBoolean(System.getProperty("chaos.strictImages", "false"));
    }

    /** 이미지 라벨. 이미지가 없으면 NotFoundException, 그 밖의 Docker 오류는 그대로 던진다(오진 방지). */
    static Map<String, String> labels(String image) {
        Map<String, String> l = DockerClientFactory.instance().client().inspectImageCmd(image).exec()
                .getConfig().getLabels();
        return l == null ? Map.of() : l;
    }
}
