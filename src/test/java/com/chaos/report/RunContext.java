package com.chaos.report;

import com.chaos.config.ConfigLoader;
import com.chaos.config.HarnessConfig;
import com.chaos.plan.RunPlanner;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/**
 * JVM 당 실행 컨텍스트. runId(yyyyMMdd-HHmmss-xxxx)를 산출물 디렉터리·셀 출처·docker 라벨에 모두 쓴다
 * (계획 개정 1 I16). 셀·메타 파일 기록은 Task 8, 저널 파일은 Task 9 에서 붙는다.
 */
public final class RunContext {

    private static final RunContext CURRENT = newCurrent();

    private static RunContext newCurrent() {
        String id = newRunId();
        // 강제 종료(Ctrl-C/SIGTERM) 경로에서도 이 실행의 도구 보조 컨테이너를 지운다(REQ-073). 1회만 등록한다.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> com.chaos.support.HelperSweeper.sweepRunHelpers(id),
                "chaos-helper-sweep"));
        return new RunContext(id, null, new FileJournal(buildChaosDir().resolve(id).resolve("journal.jsonl")), null);
    }

    private final String runId;
    private volatile String harnessSha;
    private volatile Journal journal;
    private final Path buildChaos; // null = 하니스 루트의 build/chaos

    private RunContext(String runId, String harnessSha, Journal journal, Path buildChaos) {
        this.runId = runId;
        this.harnessSha = harnessSha;
        this.journal = journal;
        this.buildChaos = buildChaos;
    }

    public static RunContext current() {
        return CURRENT;
    }

    /** 테스트용 독립 컨텍스트. */
    public static RunContext of(String runId, String harnessSha, Journal journal) {
        return new RunContext(runId, harnessSha, journal, null);
    }

    /** 테스트용 독립 컨텍스트(실행 디렉터리 위치 지정). */
    public static RunContext of(String runId, String harnessSha, Journal journal, Path buildChaos) {
        return new RunContext(runId, harnessSha, journal, buildChaos);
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
        return (buildChaos == null ? buildChaosDir() : buildChaos).resolve(runId);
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

    private final List<Cell> cells = new ArrayList<>();

    /** 셀을 즉시 build/chaos/&lt;runId&gt;/cells.jsonl 에 덧붙인다(중단돼도 원자료가 남는다). */
    public synchronized void add(Cell cell) {
        cells.add(cell);
        try {
            Files.createDirectories(dir());
            Files.writeString(dir().resolve("cells.jsonl"), CellStore.MAPPER.writer()
                    .without(com.fasterxml.jackson.databind.SerializationFeature.INDENT_OUTPUT)
                    .writeValueAsString(cell) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private final java.util.Map<String, InjectorMeta> injectorMeta = new java.util.TreeMap<>();

    /** 주입기 고정 메타를 build/chaos/&lt;runId&gt;/injectors.json 에 남긴다(저널 요약 머리용). */
    public synchronized void recordInjectorMeta(String injector, InjectorMeta meta) {
        injectorMeta.put(injector, meta);
        try {
            Files.createDirectories(dir());
            CellStore.MAPPER.writeValue(dir().resolve("injectors.json").toFile(), injectorMeta);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public synchronized List<Cell> cells() {
        return List.copyOf(cells);
    }

    /**
     * 리포트 실행 종료 처리: 이번 실행 셀을 병합 저장소에 넣고 meta.json 을 쓴다. 여러 시나리오 클래스의
     * @AfterAll 에서 불려도 멱등이다. Markdown 렌더링은 Gradle renderReport 가 한다.
     */
    public synchronized void finish(HarnessConfig cfg) {
        Path root = cfg.root();
        com.chaos.config.ReportConfig rc = cfg.report();
        try {
            // 셀 저장소는 설정이 정한다(REQ-075). 비교 실행은 gap 저장소·기준선 비교를 건드리지 않는다.
            Path storeFile = root.resolve(rc.cellStore());
            Files.createDirectories(storeFile.getParent());
            CellStore store = CellStore.load(storeFile);
            store.merge(cells);
            store.save(storeFile);
            if (!Files.exists(dir().resolve("cells.jsonl"))) {
                Files.createDirectories(dir());
                Files.writeString(dir().resolve("cells.jsonl"), "");
            }
            if (rc.keepJournals()) {
                Path copy = root.resolve("docs/reports/compare-journals/" + runId + ".jsonl");
                Files.createDirectories(copy.getParent());
                Path src = dir().resolve("journal.jsonl");
                if (Files.exists(src)) {
                    Files.copy(src, copy, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } else {
                    Files.writeString(copy, "");
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        List<String> skipped = RunPlanner.skipped(cfg);
        skipped.forEach(s -> System.out.println("[chaos] 생략: " + s));
        RunMetaIo.write(dir(), new RunMeta(runId, root.relativize(cfg.file()).toString(), harnessSha(), skipped,
                rc.cellStore()));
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
