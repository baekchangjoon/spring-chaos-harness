package com.chaos.image;

import java.nio.file.Path;
import java.util.List;

/**
 * 소스 디렉터리의 git 상태. dirty 는 추적 파일 변경만 본다(--untracked-files=no, 계획 개정 1 I7) —
 * 대상 레포의 untracked(예: .codegraph/)는 dirty 가 아니다.
 */
public record GitState(String sha, String ref, boolean dirty) {

    public static GitState of(Path dir) {
        Proc sha = Proc.run(dir, List.of("git", "rev-parse", "HEAD"));
        if (!sha.ok()) {
            throw new IllegalStateException("git 저장소가 아니다: " + dir + " (" + sha.out() + ")");
        }
        String ref = Proc.run(dir, List.of("git", "rev-parse", "--abbrev-ref", "HEAD")).out();
        boolean dirty = !Proc.run(dir, List.of("git", "status", "--porcelain", "--untracked-files=no")).out().isEmpty();
        return new GitState(sha.out(), "HEAD".equals(ref) ? "detached" : ref, dirty);
    }
}
