package com.chaos.report;

import com.chaos.config.ConfigLoader;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/**
 * JVM 당 실행 컨텍스트. runId(yyyyMMdd-HHmmss-xxxx)를 산출물 디렉터리·셀 출처·docker 라벨에 모두 쓴다
 * (계획 개정 1 I16). Task 7·8·9 에서 셀·저널·메타 기록이 붙는다.
 */
public final class RunContext {

    private static final RunContext CURRENT = new RunContext();

    private final String runId;

    private RunContext() {
        this.runId = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                + "-" + String.format("%04x", ThreadLocalRandom.current().nextInt(0x10000));
    }

    public static RunContext current() {
        return CURRENT;
    }

    public String runId() {
        return runId;
    }

    public static Path buildChaosDir() {
        return ConfigLoader.rootDir().resolve("build/chaos");
    }

    public Path dir() {
        return buildChaosDir().resolve(runId);
    }
}
