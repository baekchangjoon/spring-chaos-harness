package com.chaos.config;

import java.nio.file.Path;

/**
 * 이미지 빌드·노후 감지용 소스. dir 은 하니스 루트 기준으로 해석된 절대경로.
 *
 * @param build    {@code docker-build}(dir 의 Dockerfile) 또는 {@code dockerfile:<harness 기준 경로>}
 * @param jarBuild jar 선빌드 명령(쉘 문자열, 소스 dir 에서 sh -c 로 실행)
 * @param artifact jar 산출물 glob(dir 기준)
 */
public record SourceConfig(Path dir, String ref, String build, String jarBuild, String artifact) {

    public boolean usesHarnessDockerfile() {
        return build != null && build.startsWith("dockerfile:");
    }

    public String harnessDockerfile() {
        return build.substring("dockerfile:".length());
    }
}
