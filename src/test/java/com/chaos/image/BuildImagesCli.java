package com.chaos.image;

import com.chaos.config.ConfigLoader;
import com.chaos.config.HarnessConfig;
import com.chaos.config.TargetConfig;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Gradle buildImages 진입점. -Pchaos.targets=a,b 로 일부만 빌드한다(옛 이름 authuser 는 auth-user 별칭).
 * 일부가 실패해도 나머지는 빌드하고, 마지막에 실패 목록과 함께 exit 1(REQ-044).
 */
public final class BuildImagesCli {

    private static final Map<String, String> ALIASES = Map.of("authuser", "auth-user");

    private BuildImagesCli() {
    }

    public static void main(String[] args) {
        HarnessConfig cfg = ConfigLoader.loadDefault();
        String filter = System.getProperty("chaos.targets", "").trim();
        List<String> wanted = filter.isEmpty() ? List.of()
                : Arrays.stream(filter.split(",")).map(String::trim).map(n -> ALIASES.getOrDefault(n, n)).toList();
        for (String w : wanted) {
            if (cfg.targets().stream().noneMatch(t -> t.name().equals(w))) {
                System.err.println("FAIL  " + w + " — 설정에 없는 대상");
                System.exit(1);
            }
        }
        List<String> failed = new java.util.ArrayList<>();
        for (TargetConfig t : cfg.targets()) {
            if (!wanted.isEmpty() && !wanted.contains(t.name())) {
                continue;
            }
            System.out.println("BUILD " + t.name() + " …");
            ImageBuilder.BuildResult r = ImageBuilder.build(t, cfg.root(), Map.of());
            System.out.println(r.status() + "  " + t.name() + " — " + r.message());
            if (r.status() == ImageBuilder.BuildResult.Status.FAILED) {
                failed.add(t.name());
            } else if (r.status() == ImageBuilder.BuildResult.Status.OK) {
                // 변형 이미지는 기본 이미지를 새로 만든 뒤에만 다시 만든다(REQ-082)
                for (ImageBuilder.BuildResult vr : ImageBuilder.buildVariants(t, cfg.root())) {
                    System.out.println(vr.status() + "  " + vr.target() + " — " + vr.message());
                    if (vr.status() == ImageBuilder.BuildResult.Status.FAILED) {
                        failed.add(vr.target());
                    }
                }
            }
        }
        if (!failed.isEmpty()) {
            System.err.println("실패: " + failed);
            System.exit(1);
        }
    }
}
