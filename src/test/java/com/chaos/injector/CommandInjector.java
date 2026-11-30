package com.chaos.injector;

import com.chaos.config.CommandInjectorConfig;
import com.chaos.config.FaultCommandConfig;
import com.chaos.config.Substitution;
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
    private final AtomicInteger seq = new AtomicInteger();
    private final Map<Dependency, FaultSpec> lastInjected = new EnumMap<>(Dependency.class);
    private StackContext ctx;
    private String lastOutputHead = "";

    public CommandInjector(String name, CommandInjectorConfig cfg, Path outDir) {
        this.name = name;
        this.cfg = cfg;
        this.outDir = outDir;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public InjectionPoint injectionPoint() {
        return InjectionPoint.CONTAINER_RUNTIME;
    }

    @Override
    public Set<FaultKind> supported(Dependency dep) {
        Set<FaultKind> s = EnumSet.noneOf(FaultKind.class);
        cfg.faults().forEach((k, v) -> v.ifPresent(x -> s.add(k)));
        return s;
    }

    @Override
    public void onStackStarted(StackContext ctx) {
        this.ctx = ctx;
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
            Process p = new ProcessBuilder(argv).redirectOutput(out.toFile()).redirectError(err.toFile()).start();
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
            Thread.currentThread().interrupt();
            throw new IllegalStateException("인터럽트됨", e);
        }
    }

    private static String head(Path f) throws IOException {
        try (InputStream in = Files.newInputStream(f)) {
            return new String(in.readNBytes(HEAD_BYTES), StandardCharsets.UTF_8);
        }
    }
}
