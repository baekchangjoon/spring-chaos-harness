package com.chaos.injector;

import com.chaos.config.CommandInjectorConfig;
import com.chaos.config.FaultCommandConfig;
import com.chaos.config.HookConfig;
import com.chaos.config.ServiceContribution;
import com.chaos.config.Substitution;
import com.chaos.report.Journal;
import com.chaos.report.RunContext;
import com.chaos.support.Dependency;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 설정의 argv 를 쉘 없이 실행하는 범용 주입기(안 C 의 B 부분). LLM 은 관여하지 않는다 — 실행과 판정은
 * 하니스가 결정적으로 한다. 출력은 파일로 리다이렉트해 교착을 막고, 타임아웃이면 자손까지 강제 종료한다.
 */
public class CommandInjector implements FaultInjector {

    private static final int HEAD_BYTES = 2048;

    private final String name;
    private final CommandInjectorConfig cfg;
    private final Path outDir;
    private final Path harnessRoot;
    private final RunContext run;
    private String prepareFailure;
    private volatile Process running; // 실행 중 명령(인터럽트 시 정리용)
    private final AtomicInteger seq = new AtomicInteger();
    private final Map<Dependency, FaultSpec> lastInjected = new EnumMap<>(Dependency.class);
    private StackContext ctx;
    private String lastOutputHead = "";

    /** 1단계 형식: 루트는 작업 디렉터리, 저널 없음. */
    public CommandInjector(String name, CommandInjectorConfig cfg, Path outDir) {
        this(name, cfg, outDir, Path.of("").toAbsolutePath(), null);
    }

    /**
     * @param harnessRoot 상대경로 스크립트(argv[0])의 기준(REQ-070)
     * @param run         prepare/cleanup 저널 행을 남길 실행 컨텍스트(null 이면 남기지 않음)
     */
    public CommandInjector(String name, CommandInjectorConfig cfg, Path outDir, Path harnessRoot, RunContext run) {
        this.name = name;
        this.cfg = cfg;
        this.outDir = outDir;
        this.harnessRoot = harnessRoot;
        this.run = run;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public InjectionPoint injectionPoint() {
        return cfg.injectionPoint();
    }

    @Override
    public String unit() {
        return cfg.unit();
    }

    @Override
    public VerifyMode verifyMode() {
        return cfg.verifyMode();
    }

    @Override
    public Optional<String> prepareFailure() {
        return Optional.ofNullable(prepareFailure);
    }

    /** 서비스 기여: 변형 이미지와 env(치환 전 원문 — 스택이 ${chaos.target.profile} 을 치환한다). */
    @Override
    public void customize(StackSpec spec) {
        ServiceContribution svc = cfg.service();
        if (svc == null) {
            return;
        }
        if (svc.imageVariant() != null) {
            spec.serviceImageVariant(svc.imageVariant());
        }
        spec.serviceEnvAll(svc.env());
    }

    /** 서비스 자원 장애 종류. SERVICE 대상에서만 지원하고, 나머지 종류는 의존성 대상에서만 지원한다(REQ-107). */
    static final Set<FaultKind> RESOURCE_KINDS = EnumSet.of(FaultKind.CPU_SATURATE, FaultKind.MEM_PRESSURE);

    @Override
    public Set<FaultKind> supported(Dependency dep) {
        Set<FaultKind> s = EnumSet.noneOf(FaultKind.class);
        boolean service = dep == Dependency.SERVICE;
        cfg.faults().forEach((k, v) -> v.ifPresent(x -> {
            if (RESOURCE_KINDS.contains(k) == service) {
                s.add(k);
            }
        }));
        return s;
    }

    /** 스택 기동 후 prepare 훅을 실행한다. 실패는 예외 없이 prepareFailure 로 보관한다(REQ-071). */
    @Override
    public void onStackStarted(StackContext ctx) {
        this.ctx = ctx;
        HookConfig prepare = cfg.prepare();
        if (prepare == null) {
            return;
        }
        for (Dependency dep : hookScope(prepare)) {
            Map<String, String> vars = hookVars(dep);
            long t0 = System.nanoTime();
            String error = null;
            try {
                Result r = run(Substitution.chaosVars(prepare.argv(), vars), cfg.hookTimeoutSeconds());
                if (r.exit != 0) {
                    error = "prepare exit " + r.exit + ": " + r.head.strip();
                }
            } catch (RuntimeException ex) {
                error = "prepare 실패: " + ex.getMessage();
            }
            hookRow("prepare", dep, (System.nanoTime() - t0) / 1_000_000, error);
            if (error != null) {
                prepareFailure = error;
                return;
            }
        }
    }

    /** 스택 종료 때 cleanup 훅(1회 재시도, 예외 없음). 스택이 기동되지 않았으면 실행하지 않는다(REQ-072). */
    @Override
    public void close() {
        HookConfig cleanup = cfg.cleanup();
        if (cleanup == null) {
            return;
        }
        if (ctx == null) {
            System.err.println("[" + name + "] 스택이 기동되지 않아 cleanup 을 건너뛴다(보조 컨테이너는 스윕이 정리)");
            return;
        }
        for (Dependency dep : hookScope(cleanup)) {
            Map<String, String> vars = hookVars(dep);
            long t0 = System.nanoTime();
            String error = null;
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    Result r = run(Substitution.chaosVars(cleanup.argv(), vars), cfg.hookTimeoutSeconds());
                    error = r.exit == 0 ? null : "cleanup exit " + r.exit + ": " + r.head.strip();
                } catch (RuntimeException ex) {
                    error = "cleanup 실패: " + ex.getMessage();
                }
                if (error == null) {
                    break;
                }
            }
            if (error != null) {
                System.err.println("[" + name + "] " + error);
            }
            hookRow("cleanup", dep, (System.nanoTime() - t0) / 1_000_000, error);
        }
    }

    /** 훅 실행 단위: STACK 이면 [null] 1회, DEPENDENCY 면 스택의 의존성마다. */
    private List<Dependency> hookScope(HookConfig h) {
        if (h.scope() == HookConfig.Scope.STACK) {
            return java.util.Collections.singletonList(null);
        }
        return ctx.dependencies().stream().sorted().toList();
    }

    private Map<String, String> hookVars(Dependency dep) {
        if (dep != null) {
            return ctx.vars(dep);
        }
        Map<String, String> v = new HashMap<>(ctx.vars(Dependency.DB));
        v.keySet().removeIf(k -> k.startsWith("dep.") || k.startsWith("fault."));
        return v;
    }

    private void hookRow(String source, Dependency dep, long ms, String error) {
        if (run == null) {
            return;
        }
        run.journal().append(new Journal.JournalEntry(run.runId(), run.harnessSha(), name, ctx.targetName(), null, null,
                ms, 0, null, null, error, source, dep == null ? null : dep.name(), null, null,
                cfg.verifyMode().yaml(), ctx.stackId()));
    }

    /** 마지막 inject 명령 출력의 앞 2KB(저널용). */
    public String lastOutputHead() {
        return lastOutputHead;
    }

    @Override
    public FaultHandle inject(FaultSpec spec) {
        FaultCommandConfig fc = cfg.faults().getOrDefault(spec.kind(), Optional.empty())
                .orElseThrow(() -> new UnsupportedFaultException(name, spec.kind(), spec.dependency()));
        Map<String, String> vars = vars(spec);
        Result r;
        try {
            r = run(Substitution.chaosVars(fc.inject(), vars), fc.timeoutSeconds());
        } catch (RuntimeException e) {
            // 타임아웃 등으로 중간에 끊긴 inject 는 일부 효과가 남았을 수 있다 — 추적하고 best-effort 원복
            lastInjected.put(spec.dependency(), spec);
            try {
                run(Substitution.chaosVars(fc.recover(), vars), fc.timeoutSeconds());
            } catch (RuntimeException ignored) {
                // 원래 예외를 보고하는 것이 우선
            }
            throw e;
        }
        lastOutputHead = r.head;
        if (r.exit != 0) {
            lastInjected.put(spec.dependency(), spec);
            // 일부 효과가 남았을 수 있으므로 best-effort 원복(계획 Review Focus 4)
            try {
                run(Substitution.chaosVars(fc.recover(), vars), fc.timeoutSeconds());
            } catch (RuntimeException ignored) {
                // 주입 실패를 보고하는 것이 우선
            }
            throw new IllegalStateException(name + " inject 실패(exit " + r.exit + "): " + r.head);
        }
        lastInjected.put(spec.dependency(), spec);
        return new FaultHandle() {
            private boolean closed;

            @Override
            public Verification verifyActive() {
                return verify(fc, vars);
            }

            @Override
            public void close() {
                if (closed) {
                    return;
                }
                RuntimeException last = null;
                for (int attempt = 0; attempt < 2; attempt++) {
                    try {
                        Result rr = run(Substitution.chaosVars(fc.recover(), vars), fc.timeoutSeconds());
                        if (rr.exit == 0) {
                            closed = true;
                            return;
                        }
                        last = new IllegalStateException("recover exit " + rr.exit + ": " + rr.head);
                    } catch (RuntimeException e) {
                        last = e;
                    }
                }
                throw new RestoreFailedException(name + " 원복 실패: " + spec, last);
            }
        };
    }

    @Override
    public Verification verifyClean(Dependency dep) {
        FaultSpec spec = lastInjected.get(dep);
        if (spec == null) {
            return Verification.INACTIVE;
        }
        FaultCommandConfig fc = cfg.faults().get(spec.kind()).orElseThrow();
        List<String> cleanArgv = fc.verifyCleanCommand() != null ? fc.verifyCleanCommand() : fc.verify();
        if (fc.verifyCleanExpect() != null && cleanArgv != null) {
            // 원복 확인은 "깨끗함"을 문자 그대로 요구한다 — mismatch(다른 장애 잔존)도 깨끗하지 않다(REQ-086).
            // verifyCleanCommand 가 있으면 그 argv 를 쓴다(자원 장애는 확인 모드가 달라야 한다, REQ-126)
            Result r = run(Substitution.chaosVars(cleanArgv, vars(spec)), fc.timeoutSeconds());
            boolean clean = r.exit == 0 && r.stdout.trim().equals(fc.verifyCleanExpect().trim());
            return clean ? Verification.INACTIVE : Verification.ACTIVE;
        }
        return verify(fc, vars(spec));
    }

    /** verify stdout(trim)이 기대값과 같으면 장애가 걸려 있다(ACTIVE). verify 가 없으면 UNVERIFIED. */
    private Verification verify(FaultCommandConfig fc, Map<String, String> vars) {
        if (fc.verify() == null) {
            return Verification.UNVERIFIED;
        }
        Result r = run(Substitution.chaosVars(fc.verify(), vars), fc.timeoutSeconds());
        boolean matches = r.exit == 0 && r.stdout.trim().equals(fc.verifyExpect() == null ? "" : fc.verifyExpect().trim());
        return matches ? Verification.ACTIVE : Verification.INACTIVE;
    }

    private Map<String, String> vars(FaultSpec spec) {
        Map<String, String> v = new HashMap<>(ctx == null ? Map.of() : ctx.vars(spec.dependency()));
        spec.params().forEach((k, val) -> v.put("fault." + k, String.valueOf(val)));
        return v;
    }

    private record Result(int exit, String stdout, String head) {
    }

    private Result run(List<String> argv, int timeoutSeconds) {
        try {
            Files.createDirectories(outDir);
            int n = seq.incrementAndGet();
            Path out = outDir.resolve(name + "-" + n + ".out");
            Path err = outDir.resolve(name + "-" + n + ".err");
            Process p = running = new ProcessBuilder(resolveScript(argv)).redirectOutput(out.toFile()).redirectError(err.toFile())
                    .directory(harnessRoot.toFile()).start();
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
                p.waitFor(2, TimeUnit.SECONDS);
                throw new CommandTimeoutException(name + " 명령이 " + timeoutSeconds + "s 안에 끝나지 않음: " + argv);
            }
            String head = head(out);
            String stdout = Files.size(out) <= 64 * 1024 ? Files.readString(out, StandardCharsets.UTF_8) : head;
            return new Result(p.exitValue(), stdout, head.isEmpty() ? head(err) : head);
        } catch (IOException e) {
            throw new UncheckedIOException(name + " 명령 실행 실패: " + argv, e);
        } catch (InterruptedException e) {
            // 인터럽트(예: assertTimeoutPreemptively)에도 명령과 자손을 남기지 않는다(리뷰 I4)
            Process p = running;
            if (p != null) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
            }
            Thread.currentThread().interrupt();
            throw new IllegalStateException("인터럽트됨", e);
        }
    }

    /** argv[0] 이 '/' 를 포함한 상대경로면 하니스 루트 기준으로 절대화한다(REQ-070). */
    private List<String> resolveScript(List<String> argv) {
        String cmd = argv.get(0);
        if (!cmd.contains("/") || Path.of(cmd).isAbsolute()) {
            return argv;
        }
        List<String> out = new java.util.ArrayList<>(argv);
        out.set(0, harnessRoot.resolve(cmd).normalize().toString());
        return out;
    }

    private static String head(Path f) throws IOException {
        try (InputStream in = Files.newInputStream(f)) {
            return new String(in.readNBytes(HEAD_BYTES), StandardCharsets.UTF_8);
        }
    }
}
