package com.chaos.report;

import com.chaos.config.ConfigLoader;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/**
 * JVM 당 실행 컨텍스트. runId(yyyyMMdd-HHmmss-xxxx)를 산출물 디렉터리·셀 출처·docker 라벨에 모두 쓴다
 * (계획 개정 1 I16). 셀·메타 파일 기록은 Task 8, 저널 파일은 Task 9 에서 붙는다.
 */
public final class RunContext {

    private static final RunContext CURRENT = new RunContext(newRunId(), null, Journal.NOOP);

    private final String runId;
    private volatile String harnessSha;
    private volatile Journal journal;

    private RunContext(String runId, String harnessSha, Journal journal) {
        this.runId = runId;
        this.harnessSha = harnessSha;
        this.journal = journal;
    }

    public static RunContext current() {
        return CURRENT;
    }

    /** 테스트용 독립 컨텍스트. */
    public static RunContext of(String runId, String harnessSha, Journal journal) {
        return new RunContext(runId, harnessSha, journal);
    }

    private static String newRunId() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                + "-" + String.format("%04x", ThreadLocalRandom.current().nextInt(0x10000));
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

    /** 하니스 커밋(짧은 SHA). git 이 없으면 unknown. */
    public String harnessSha() {
        if (harnessSha == null) {
            harnessSha = git("rev-parse", "--short", "HEAD");
        }
        return harnessSha;
    }

    public Journal journal() {
        return journal;
    }

    void setJournal(Journal journal) {
        this.journal = journal;
    }

    static String git(String... args) {
        try {
            String[] cmd = new String[args.length + 3];
            cmd[0] = "git";
            cmd[1] = "-C";
            cmd[2] = ConfigLoader.rootDir().toString();
            System.arraycopy(args, 0, cmd, 3, args.length);
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes()).trim();
            return p.waitFor() == 0 && !out.isEmpty() ? out : "unknown";
        } catch (Exception e) {
            return "unknown";
        }
    }
}
