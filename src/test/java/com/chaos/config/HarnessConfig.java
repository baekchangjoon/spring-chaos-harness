package com.chaos.config;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** 하니스 설정 루트(chaos-harness.yaml). {@link ConfigLoader#load} 로만 만든다. */
public record HarnessConfig(int version, StackConfig stack, Defaults defaults, List<TargetConfig> targets,
                            Map<String, InjectorConfig> injectors, List<RunConfig> runs, Path file, Path root,
                            ReportConfig report) {

    public record StackConfig(String toxiproxyImage) {
        public static final String DEFAULT_TOXIPROXY = "ghcr.io/shopify/toxiproxy:2.11.0";
    }

    /** probeTimeoutSeconds: SPI 판정 프로브(S0·S1·S1b·S3·S6·S7) 타임아웃. 기본값은 기존 고정값 15초와 같다. */
    public record Defaults(int probeTimeoutSeconds) {
        public static final int DEFAULT_PROBE_TIMEOUT = 15;
    }

    public TargetConfig target(String name) {
        return targets.stream().filter(t -> t.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("설정에 없는 대상: " + name));
    }

    public List<TargetConfig> publicTargets() {
        return targets.stream().filter(t -> t.visibility() == Visibility.PUBLIC).toList();
    }
}
