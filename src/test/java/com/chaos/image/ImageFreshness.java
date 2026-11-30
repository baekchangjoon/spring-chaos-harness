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
 * chaos.dirty=true, 현재 작업트리 dirty, Dockerfile 해시 불일치. 기본은 경고, strict 면 실패.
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
        if (src == null || !Files.isDirectory(src.dir())) {
            System.out.println("[freshness] " + t.name() + ": source 미지정/미존재로 점검 생략");
            return new Report(t.name(), List.of(), true);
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
