package com.chaos.image;

import com.chaos.config.TargetConfig;
import java.nio.file.Path;

/**
 * 스택 기동 전 노후 검사(REQ-083). strict 일 때만 검사한다 — strict 가 아니면 경고는 ServicePreconditionTest 가 낸다.
 * 모든 스택 경로(리포트 실행, 서비스 self-test, CTK)가 ChaosStack.start() 첫 줄에서 이 게이트를 지난다.
 */
public final class StrictImageGate {

    /** (대상, 변형 이름 또는 null) → 노후 보고. */
    @FunctionalInterface
    public interface Freshness {
        ImageFreshness.Report check(TargetConfig t, String variant);
    }

    private StrictImageGate() {
    }

    public static Freshness real(Path root) {
        return (t, v) -> v == null ? ImageFreshness.check(t, root) : ImageFreshness.checkVariant(t, v, root);
    }

    public static void check(TargetConfig t, String variant, Path root, boolean strict, Freshness freshness) {
        if (!strict || t == null) {
            return;
        }
        ImageFreshness.enforce((freshness == null ? real(root) : freshness).check(t, variant), true);
    }
}
