package com.chaos.ctk;

import com.chaos.config.HarnessConfig;
import com.chaos.config.TargetConfig;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Chaos Toolkit 실험 실행 조건(REQ-098): cm4sb 주입기가 있고 petclinic 이 cm4sb 변형을 선언했을 때만. */
public final class CtkConditions {

    public static final String INJECTOR = "cm4sb";
    public static final String TARGET = "petclinic";

    private CtkConditions() {
    }

    public static boolean applies(HarnessConfig cfg) {
        return reason(cfg) == null;
    }

    /** 조건이 맞지 않는 사유. 맞으면 null. */
    public static String reason(HarnessConfig cfg) {
        if (!cfg.injectors().containsKey(INJECTOR)) {
            return "설정에 cm4sb 주입기가 없다";
        }
        TargetConfig t = cfg.targets().stream().filter(x -> x.name().equals(TARGET)).findFirst().orElse(null);
        if (t == null || !t.variants().containsKey(INJECTOR)) {
            return "petclinic 대상이 없거나 cm4sb 변형(variants.cm4sb)을 선언하지 않았다";
        }
        return null;
    }

    /** 사유를 실행 디렉터리의 ctk/skipped.txt 에만 쓴다(docs·meta 는 건드리지 않는다). */
    public static void recordSkip(Path runDir, String reason) {
        try {
            Files.createDirectories(runDir.resolve("ctk"));
            Files.writeString(runDir.resolve("ctk/skipped.txt"), reason + "\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
