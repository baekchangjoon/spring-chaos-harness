package com.chaos.scenario;

import com.chaos.config.Wiring;
import com.chaos.injector.FaultHandle;
import com.chaos.injector.FaultInjector;
import com.chaos.injector.FaultKind;
import com.chaos.injector.FaultSpec;
import com.chaos.injector.RestoreFailedException;
import com.chaos.injector.Verification;
import com.chaos.plan.PlannedCell;
import com.chaos.plan.RunPlanner;
import com.chaos.plan.RunUnit;
import com.chaos.plan.ScenarioId;
import com.chaos.report.Attempt;
import com.chaos.report.AttemptAggregation;
import com.chaos.report.Cell;
import com.chaos.report.Journal;
import com.chaos.report.RunContext;
import com.chaos.report.Verdict;
import com.chaos.support.Dependency;
import com.chaos.support.HttpProbe;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 실행 단위 1개의 시나리오를 순서대로 돌리며 원복·판정 규칙(설계 5.3 규칙표, 5.14-12)을 강제한다.
 * 판정식은 {@link ScenarioJudge} 에 있고 이 클래스는 언제 판정하고 언제 판정하지 않을지만 정한다.
 * 2단계: 시나리오별 반복(attempts)과 집계(REQ-079~081), prepare 실패 처리(REQ-071).
 */
public final class ScenarioRunner {

    static final String UNVERIFIED_MARK = " (주입 미검증)";
    static final String RESTORE_FAILED_MARK = " restore-failed";
    /** R1 부하 워커 수 — 도구 간 강도 정규화를 위해 고정한다(3단계 설계 5.2, D-35). */
    static final int R1_WORKERS = 4;
    /** R1 활성 임계값(제한 대비 CPU %). 프로브 직후 관측이 이 값 미만이면 부하 소실이다. */
    static final int R1_ACTIVE_CPU_PCT = 80;
    /** R2 ChaosBlade 용 제한 대비 목표 %(설계 5.2). */
    static final int R2_PCT = 85;
    /** U0 관측 재시도 횟수(빈 관측 연속 횟수 상한). */
    static final int U0_ATTEMPTS = 3;
    /** 사망 후 재기동 시 baseline 복귀 대기 상한(초, I4 와 같다). */
    static final int DEATH_BASELINE_SEC = 120;
    /** 판정 프로브 기본 타임아웃(초). 설정 defaults.probeTimeoutSeconds 의 기본값과 같다. */
    public static final int DEFAULT_PROBE_SECONDS = com.chaos.config.HarnessConfig.Defaults.DEFAULT_PROBE_TIMEOUT;

    private ScenarioRunner() {
    }

    /** gap 저장소 실행(반복 1 셀에 attempts 를 남기지 않는다). */
    public static List<Cell> run(RunUnit unit, ScenarioEnv env, RunContext ctx) {
        return run(unit, env, ctx, false);
    }

    /** @param attemptsAlways 비교 저장소 실행이면 true — 반복 1 셀도 attempts 1개를 남긴다(매트릭스 값의 출처). */
    public static List<Cell> run(RunUnit unit, ScenarioEnv env, RunContext ctx, boolean attemptsAlways) {
        return run(unit, env, ctx, attemptsAlways, DEFAULT_PROBE_SECONDS);
    }

    /** @param probeSeconds 판정 프로브 타임아웃(설정 defaults.probeTimeoutSeconds) */
    public static List<Cell> run(RunUnit unit, ScenarioEnv env, RunContext ctx, boolean attemptsAlways, int probeSeconds) {
        return new Run(unit, env, ctx, attemptsAlways, probeSeconds).run();
    }

    /** 리포트 실행의 주입 1건을 저널에 남긴다(1단계 형식, 시도 1·도메인·배선 미기록). */
    public static void recordInjection(RunContext ctx, FaultInjector injector, String target, ScenarioId s,
                                       FaultKind kind, long injectMs, long recoverMs, Verification va,
                                       Verification vc, String error) {
        recordInjection(ctx, injector, target, s, kind, injectMs, recoverMs, va, vc, error, null, null, 1);
    }

    /** 리포트 실행의 주입 1건(REQ-036·081). 셀 키(도메인·배선)와 시도 번호로 셀과 대응한다. */
    public static void recordInjection(RunContext ctx, FaultInjector injector, String target, ScenarioId s,
                                       FaultKind kind, long injectMs, long recoverMs, Verification va,
                                       Verification vc, String error, Dependency dep, Wiring wiring, int attempt) {
        recordInjection(ctx, injector, target, s, kind, injectMs, recoverMs, va, vc, error, dep, wiring, attempt, null);
    }

    /** 자원 시도의 주입 1건. died 는 컨테이너가 사망한 시도만 true, 아니면 null(3단계 설계 5.3 journal 계약). */
    public static void recordInjection(RunContext ctx, FaultInjector injector, String target, ScenarioId s,
                                       FaultKind kind, long injectMs, long recoverMs, Verification va,
                                       Verification vc, String error, Dependency dep, Wiring wiring, int attempt,
                                       Boolean died) {
        ctx.journal().append(new Journal.JournalEntry(ctx.runId(), ctx.harnessSha(), injector.name(), target,
                s.id(), kind, injectMs, recoverMs, va, vc, error, "report", dep == null ? null : dep.name(),
                wiring == null ? null : wiring.display(), attempt, injector.verifyMode().yaml(), null, died));
    }

    /** 계획 규칙(SPI 밖 시나리오의 고정 injector/wiring)을 따르는 셀 1개. 다른 시나리오 클래스도 이걸로 만든다. */
    public static Cell cell(RunUnit unit, ScenarioId s, Verdict v, boolean min, boolean ideal, String evidence,
                            String imageId, String sourceRev, RunContext ctx) {
        PlannedCell pc = RunPlanner.cellOf(unit, s);
        return new Cell(ctx.runId(), pc.injector(), pc.wiring(), pc.domain(), pc.service(), s, s.label(),
                v, min, ideal, evidence, imageId, sourceRev, ctx.harnessSha(), Instant.now().toString());
    }

    private static final class Run {
        final RunUnit unit;
        final ScenarioEnv env;
        final RunContext ctx;
        final boolean attemptsAlways;
        final int probeSec;
        final String stim;
        final Dependency dep;
        final List<Cell> cells = new ArrayList<>();
        HttpProbe.Result baseline;
        String abort; // null 이 아니면 남은 시나리오는 INVALID(abort)

        // 시도 수집: 측정 중인 시나리오의 시도 결과와 관측(프로브)을 모은다
        List<Attempt> attempts;
        int attemptNo;
        HttpProbe.Result lastProbe;
        HttpProbe.PoolResult lastPool;
        Boolean lastRecovered;

        Run(RunUnit unit, ScenarioEnv env, RunContext ctx, boolean attemptsAlways, int probeSec) {
            this.unit = unit;
            this.env = env;
            this.ctx = ctx;
            this.attemptsAlways = attemptsAlways;
            this.probeSec = probeSec;
            this.stim = unit.target().stimulus();
            this.dep = unit.domain().viaSpi() ? unit.domain().dependency() : null;
        }

        List<Cell> run() {
            baseline = env.probe(stim, 10);
            if (!baseline.responded()) {
                abort = "baseline 실패";
            }
            for (ScenarioId s : unit.scenarios()) {
                if (abort != null) {
                    add(s, Verdict.INVALID, false, false, "INVALID(" + abort + ")");
                } else if (s == ScenarioId.S6) {
                    runS6();
                } else if (s == ScenarioId.S0) {
                    measured(s, () -> {
                        lastProbe = env.probe(stim, probeSec);
                        addJudged(s, ScenarioJudge.s0(lastProbe), "");
                    });
                } else if (s == ScenarioId.R1 || s == ScenarioId.R2) {
                    runResource(s);
                } else {
                    runSpi(s);
                }
            }
            return cells;
        }

        private void runS6() {
            String table = unit.target().db().lockTable();
            if (table == null) {
                add(ScenarioId.S6, Verdict.NA, true, false, "N/A: lockTable 없음(특정 테이블을 조회하지 않는 엔드포인트)");
                return;
            }
            HttpProbe.Result r = null;
            String err = null;
            try (AutoCloseable lock = env.holdTableLock(table)) {
                r = env.probe(stim, probeSec);
            } catch (Exception e) {
                // 락 해제 실패가 측정한 verdict 를 덮어쓰지 않게 한다(기준선 코드와 같은 의도)
                if (r == null) {
                    err = e.getClass().getSimpleName();
                }
            }
            if (r == null) {
                add(ScenarioId.S6, Verdict.INVALID, false, false, "INVALID(락 주입 오류: " + err + ")");
            } else {
                addJudged(ScenarioId.S6, ScenarioJudge.s6(r, baseline), "");
            }
            if (!env.awaitBaseline(stim, baseline.status(), 30)) {
                abort("baseline 미복귀");
            }
        }

        private void runSpi(ScenarioId s) {
            FaultKind kind = s.requiredFault().orElseThrow();
            if (spiReady(s, kind)) {
                measured(s, () -> runSpiOnce(s, kind));
            }
        }

        /** 지원(N/S)·준비 실패를 확인한다. 측정할 수 있으면 true, 아니면 셀을 남기고 false. */
        private boolean spiReady(ScenarioId s, FaultKind kind) {
            FaultInjector inj = env.injector();
            if (!inj.supported(dep).contains(kind)) {
                add(s, Verdict.NS, false, false, "N/S: " + inj.name() + " 은(는) " + kind + " 미지원");
                return false;
            }
            var prepareFailure = inj.prepareFailure();
            if (prepareFailure.isPresent()) {
                add(s, Verdict.INVALID, false, false, "INVALID(준비 실패: " + prepareFailure.get() + ")");
                return false;
            }
            return true;
        }

        // ------------------------------------------------------------ 3단계 자원 시도(설계 5.3)

        /** R1·R2. 지원·준비를 확인한 뒤 시도마다 {@link #runResourceOnce} 를 처음부터 돈다. */
        private void runResource(ScenarioId s) {
            FaultKind kind = s.requiredFault().orElseThrow();
            if (spiReady(s, kind)) {
                measured(s, () -> runResourceOnce(s, kind));
            }
        }

        /** 자원 시도 1회의 관측·결과. died 는 사망을 처음 관측한 단계(inject|verify|probe|final), 없으면 null. */
        private static final class ResourceAttempt {
            String phase = "prepare";
            boolean injected;
            OnceHandle handle;
            boolean restored = true;
            long injectMs;
            long recoverMs;
            Verification va;
            Verification vc;
            boolean cleanChecked;
            boolean restoreOk = true;
            String died;
            String error;
            Verdict verdict;
            ScenarioJudge.Judgement judgement;
            String evidence;

            void invalid(String reason) {
                verdict = Verdict.INVALID;
                evidence = "INVALID(" + reason + ")";
            }

            void judged(ScenarioJudge.Judgement j, String suffix) {
                judgement = j;
                verdict = j.minMet() ? Verdict.PASS : Verdict.RED;
                evidence = j.evidence() + suffix;
            }
        }

        /**
         * 자원 시도 1회(설계 5.3 순서). recover·verifyClean·제한 원복(9~11)은 finally 로 묶여 주입 실패, verify 예외,
         * 프로브 예외, 인터럽트에서도 실행된다. 사망 판정은 응답·부하 소실 판정보다 우선한다(REQ-121).
         */
        private void runResourceOnce(ScenarioId s, FaultKind kind) {
            ResourceLimit limit = ResourceLimit.of(s);
            ServiceState start = env.serviceState();
            ResourceAttempt a = new ResourceAttempt();
            try {
                env.applyLimit(limit);
                measureResource(s, start, a);
            } catch (RuntimeException e) {
                a.error = e.getMessage();
                if (a.died == null && a.injected && deadOrUnknown(start, a)) {
                    a.died = a.phase;
                } else if (a.died == null) {
                    a.invalid((a.injected ? "주입 후 오류: " : "자원 시도 준비 오류: ") + e.getMessage());
                }
            } finally {
                // CommandInjector 는 인터럽트 표식을 다시 세운다 — 그대로 두면 원복 명령의 waitFor 가 즉시 실패한다
                boolean interrupted = Thread.interrupted();
                try {
                    cleanupResource(start, limit, a);
                } finally {
                    if (interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
            recordResource(s, kind, a);
        }

        /** 3~8단계: 제한 하 무부하 측정 → (R2) 점유량 → inject → 사망·verify → 프로브 → 사망·관측 → 판정. */
        private void measureResource(ScenarioId s, ServiceState start, ResourceAttempt a) {
            HttpProbe.Result limitedBase = env.probe(stim, 10);
            if (!limitedBase.responded()) {
                a.invalid("제한 하 기준 응답 실패: " + limitedBase.evidence(limitedBase));
                return;
            }
            FaultSpec spec;
            long activeMb = 0;
            if (s == ScenarioId.R1) {
                spec = FaultSpec.cpuSaturate(R1_WORKERS);
            } else {
                Optional<Load> u0 = observeWithRetry();
                if (u0.isEmpty()) {
                    a.invalid("관측 불가: 무부하 사용량(docker stats)이 " + U0_ATTEMPTS + "회 연속 비었다");
                    return;
                }
                Optional<ResourceBudget> budget = ResourceBudget.of(u0.get().memMb());
                if (budget.isEmpty()) {
                    a.invalid("제한 하 여유 부족: U0 " + u0.get().memMb() + "MB, 여유 "
                            + (ResourceBudget.LIMIT_MB - u0.get().memMb()) + "MB < " + ResourceBudget.MIN_HEADROOM_MB + "MB");
                    return;
                }
                ResourceBudget b = budget.get();
                activeMb = b.activeMb();
                spec = FaultSpec.memPressure(b.bytes(), R2_PCT, b.activeMb(), b.cleanMb());
            }
            FaultInjector inj = env.injector();
            a.injected = true;
            a.phase = "inject";
            long t0 = System.nanoTime();
            FaultHandle h;
            try {
                h = inj.inject(spec);
            } catch (RuntimeException e) {
                // inject 실패: 먼저 사망 검사 — 도구가 컨테이너를 죽인 시점에 따라 판정이 갈리지 않게 한다(5단계)
                a.injectMs = ms(t0);
                a.error = e.getMessage();
                if (deadOrUnknown(start, a)) {
                    a.died = "inject";
                } else {
                    a.invalid("주입 실패: " + e.getMessage());
                }
                return;
            }
            a.injectMs = ms(t0);
            a.handle = new OnceHandle(h);
            if (dead(start)) {
                a.died = "inject";
                return;
            }
            a.phase = "verify";
            a.va = a.handle.verifyActive();
            if (dead(start)) {
                a.died = "verify";
                return;
            }
            if (a.va == Verification.INACTIVE) {
                a.error = "verifyActive=INACTIVE";
                a.invalid("주입 실패: verifyActive=INACTIVE");
                return;
            }
            a.phase = "probe";
            lastProbe = env.probe(stim, probeSec);
            if (dead(start)) {
                a.died = "probe";
                return;
            }
            Optional<Load> load = env.observeLoad();
            String mark = a.va == Verification.UNVERIFIED ? UNVERIFIED_MARK : "";
            if (load.isEmpty()) {
                a.invalid("부하 소실: 프로브 직후 관측 없음");
                return;
            }
            Load l = load.get();
            if (s == ScenarioId.R1) {
                long cpu = Math.round(l.cpuPct());
                if (l.cpuPct() < R1_ACTIVE_CPU_PCT) {
                    a.invalid("부하 소실: CPU " + cpu + "% < " + R1_ACTIVE_CPU_PCT + "%");
                    return;
                }
                a.judged(ScenarioJudge.r1(lastProbe, limitedBase), ", 부하 CPU " + cpu + "%" + mark);
            } else {
                if (l.memMb() < activeMb) {
                    a.invalid("부하 소실: 메모리 " + l.memMb() + "MB < " + activeMb + "MB");
                    return;
                }
                a.judged(ScenarioJudge.r2(lastProbe, limitedBase, false),
                        ", 메모리 " + l.memMb() + "/" + ResourceBudget.LIMIT_MB + "MB" + mark);
            }
        }

        /** U0 관측: 빈 관측은 최대 3회까지 다시 읽는다(시작 직후 "--"). */
        private Optional<Load> observeWithRetry() {
            for (int i = 0; i < U0_ATTEMPTS; i++) {
                Optional<Load> l = env.observeLoad();
                if (l.isPresent()) {
                    return l;
                }
            }
            return Optional.empty();
        }

        /** 9~11-1단계: recover → (생존) verifyClean(제한 유지) → 제한 원복 → 최종 사망 검사 → (사망) 재기동 뒤 verifyClean. */
        private void cleanupResource(ServiceState start, ResourceLimit limit, ResourceAttempt a) {
            if (a.handle != null) {
                long r0 = System.nanoTime();
                a.restored = a.handle.closeQuietly();
                a.recoverMs = ms(r0);
            }
            if (a.injected && a.died == null) {
                verifyCleanInto(a);
            }
            try {
                a.restoreOk = env.restoreLimit(limit);
            } catch (RuntimeException e) {
                a.restoreOk = false;
                a.error = join(a.error, "제한 원복 오류: " + e.getMessage());
            }
            if (a.injected && a.died == null) {
                try {
                    if (dead(start)) {
                        a.died = "final";
                        // 앞의 verifyClean 은 죽은 컨테이너에서 읽은 값이다 — 재기동 뒤 다시 확인한다(REQ-122, 5.3 10단계)
                        a.cleanChecked = false;
                    }
                } catch (RuntimeException e) {
                    a.restoreOk = false; // 상태를 알 수 없다 — 스택을 버린다
                    a.error = join(a.error, "최종 사망 검사 오류: " + e.getMessage());
                }
            }
            if (a.injected && !a.cleanChecked) {
                verifyCleanInto(a); // 사망한 시도: 제한 원복(재기동) 뒤 실제 값을 기록한다
            }
        }

        private void verifyCleanInto(ResourceAttempt a) {
            a.cleanChecked = true;
            try {
                a.vc = env.injector().verifyClean(Dependency.SERVICE);
            } catch (RuntimeException e) {
                a.vc = null;
                a.error = join(a.error, "verifyClean 오류: " + e.getMessage());
            }
        }

        /** 셀 시도·저널 행을 남기고 경계 규칙(원복 실패 → REQ-079 경로, baseline 복귀 대기 30/120초)을 적용한다. */
        private void recordResource(ScenarioId s, FaultKind kind, ResourceAttempt a) {
            boolean leftover = (a.handle != null && !a.restored)
                    || (a.injected && (a.vc == null || a.vc == Verification.ACTIVE));
            boolean restoreFailed = !a.restoreOk || leftover;
            if (a.injected) {
                Verification va = a.va != null ? a.va : (a.died != null ? Verification.UNVERIFIED : null);
                String error = a.handle != null && !a.restored ? join(a.error, "restore failed") : a.error;
                recordInjection(ctx, env.injector(), unit.target().name(), s, kind, a.injectMs, a.recoverMs, va, a.vc,
                        error, dep, unit.wiring(), attempts == null ? 1 : attemptNo, a.died != null ? Boolean.TRUE : null);
            }
            if (a.died != null) {
                add(s, Verdict.RED, false, false, "컨테이너 사망(" + a.died + ")");
            } else if (a.judgement != null) {
                add(s, a.verdict, a.judgement.minMet(), a.judgement.idealMet(),
                        a.evidence + (restoreFailed ? RESTORE_FAILED_MARK : ""));
            } else {
                add(s, Verdict.INVALID, false, false, a.evidence);
            }
            if (restoreFailed) {
                abort("선행 원복 실패");
            } else if (Thread.currentThread().isInterrupted()) {
                abort("인터럽트");
            } else if (!env.awaitBaseline(stim, baseline.status(), a.died != null ? DEATH_BASELINE_SEC : 30)) {
                abort(a.vc == Verification.UNVERIFIED ? "선행 원복 실패" : "baseline 미복귀");
            }
        }

        private boolean dead(ServiceState start) {
            return env.serviceState().diedSince(start);
        }

        /**
         * catch 안의 사망 검사. docker inspect 가 실패해도 원래 예외를 덮지 않는다 — 생존으로 보고 원래 오류 뒤에
         * 사유를 붙이며, 상태를 알 수 없으니 restoreOk=false 로 스택을 버린다(REQ-079 경로).
         */
        private boolean deadOrUnknown(ServiceState start, ResourceAttempt a) {
            try {
                return dead(start);
            } catch (RuntimeException e) {
                a.restoreOk = false;
                a.error = join(a.error, "사망 검사 오류: " + e.getMessage());
                return false;
            }
        }

        private static String join(String a, String b) {
            return a == null ? b : a + "; " + b;
        }


        /**
         * 시나리오 s 를 반복 수만큼 측정하고 셀 1개로 집계한다. 시도 중 abort 가 나면 남은 시도는 돌리지 않는다.
         * 반복 1 이고 attemptsAlways 가 아니면 1단계와 같은 셀(attempts 없음)을 남긴다.
         */
        private void measured(ScenarioId s, Runnable once) {
            int n = unit.repeatOf(s);
            attempts = new ArrayList<>();
            for (attemptNo = 1; attemptNo <= n; attemptNo++) {
                lastProbe = null;
                lastPool = null;
                lastRecovered = null;
                once.run();
                if (abort != null) {
                    break;
                }
            }
            List<Attempt> done = attempts;
            attempts = null;
            Attempt rep = done.get(AttemptAggregation.representative(done));
            Verdict v = AttemptAggregation.aggregate(done);
            boolean withAttempts = attemptsAlways || n > 1;
            Cell c = cell(unit, s, v, rep.minMet(), rep.idealMet(), rep.evidence(), env.imageId(), env.sourceRev(), ctx);
            if (withAttempts) {
                c = new Cell(c.runId(), c.injector(), c.wiring(), c.domain(), c.service(), c.scenario(), c.label(),
                        c.verdict(), c.minMet(), c.idealMet(), c.evidence(), c.imageId(), c.sourceRev(),
                        c.harnessSha(), c.timestamp(), List.copyOf(done), AttemptAggregation.flaky(done));
            }
            cells.add(c);
        }

        private void runSpiOnce(ScenarioId s, FaultKind kind) {
            FaultInjector inj = env.injector();
            long t0 = System.nanoTime();
            FaultHandle h;
            try {
                h = inj.inject(spec(s));
            } catch (RuntimeException e) {
                add(s, Verdict.INVALID, false, false, "INVALID(주입 실패: " + e.getMessage() + ")");
                journal(s, kind, ms(t0), 0, null, null, e.getMessage());
                boundary();
                return;
            }
            long injectMs = ms(t0);
            OnceHandle once = new OnceHandle(h);
            try {
                afterInject(s, kind, once, injectMs);
            } catch (RuntimeException e) {
                // 확인·측정 중 예외: 장애가 남지 않게 원복하고, 판정할 수 없으므로 INVALID 후 중단한다
                boolean restored = once.closeQuietly();
                add(s, Verdict.INVALID, false, false, "INVALID(주입 후 오류: " + e.getMessage() + ")");
                journal(s, kind, injectMs, 0, null, restored ? null : Verification.ACTIVE, e.getMessage());
                abort("선행 원복 실패");
            }
        }

        private void afterInject(ScenarioId s, FaultKind kind, OnceHandle h, long injectMs) {
            FaultInjector inj = env.injector();
            Verification va = h.verifyActive();
            if (va == Verification.INACTIVE) {
                // 시도 1개만 남긴다: verifyClean 예외가 바깥 catch 로 새면 같은 시도에 INVALID 가 하나 더 붙는다
                boolean restored = h.closeQuietly();
                add(s, Verdict.INVALID, false, false, "INVALID(주입 실패: verifyActive=INACTIVE)");
                Verification vc;
                String error = "verifyActive=INACTIVE";
                try {
                    vc = restored ? inj.verifyClean(dep) : Verification.ACTIVE;
                } catch (RuntimeException e) {
                    vc = null;
                    error += "; verifyClean 오류: " + e.getMessage();
                }
                journal(s, kind, injectMs, 0, va, vc, error);
                if (vc == null || vc == Verification.ACTIVE) {
                    abort("선행 원복 실패");
                } else if (!env.awaitBaseline(stim, baseline.status(), 30)) {
                    // 경계 규칙(REQ-036): 주입 실패 뒤에도 baseline 복귀를 확인한다(boundary() 와 같은 판단)
                    abort(vc == Verification.UNVERIFIED ? "선행 원복 실패" : "baseline 미복귀");
                }
                return;
            }
            String mark = va == Verification.UNVERIFIED ? UNVERIFIED_MARK : "";

            ScenarioJudge.Judgement j;
            Boolean recovered = null;
            boolean restored = true;
            long r0;
            switch (s) {
                case S1, S1b -> j = ScenarioJudge.s1(lastProbe = env.probe(stim, probeSec), baseline);
                case S7 -> j = ScenarioJudge.s7(lastProbe = env.probe(stim, probeSec), baseline);
                case S8 -> j = ScenarioJudge.s8(lastProbe = env.probe(stim, probeSec), baseline);
                case S2 -> j = ScenarioJudge.s2(lastProbe = env.probe(stim, 40), baseline);
                case S3 -> j = ScenarioJudge.s3(lastProbe = env.probe(stim, probeSec), baseline);
                case S4 -> j = ScenarioJudge.s4(lastPool = env.concurrent(stim, 15, 30));
                case S5 -> {
                    env.probe(stim, 10); // degraded 상태 통과
                    r0 = System.nanoTime();
                    restored = h.closeQuietly();
                    recovered = restored && env.awaitBaseline(stim, baseline.status(), 30);
                    lastRecovered = recovered;
                    j = ScenarioJudge.s5(recovered, baseline.status());
                    finish(s, kind, j, mark, injectMs, ms(r0), va, restored, recovered);
                    return;
                }
                default -> throw new IllegalStateException("SPI 시나리오가 아님: " + s);
            }
            r0 = System.nanoTime();
            restored = h.closeQuietly();
            finish(s, kind, j, mark, injectMs, ms(r0), va, restored, null);
        }

        /** 측정 셀을 남기고 경계 규칙(원복 확인 → baseline 복귀)을 적용한다. */
        private void finish(ScenarioId s, FaultKind kind, ScenarioJudge.Judgement j, String mark, long injectMs,
                            long recoverMs, Verification va, boolean restored, Boolean recoveredForS5) {
            Verification vc = restored ? env.injector().verifyClean(dep) : Verification.ACTIVE;
            journal(s, kind, injectMs, recoverMs, va, vc, restored ? null : "restore failed");
            boolean restoreFailed = !restored || vc == Verification.ACTIVE;
            boolean back = !restoreFailed && (recoveredForS5 != null
                    ? recoveredForS5 : env.awaitBaseline(stim, baseline.status(), 30));
            if (!restoreFailed && !back && vc == Verification.UNVERIFIED) {
                restoreFailed = true; // 원복을 확인할 수단이 없고 baseline 도 안 돌아옴 → 원복 실패로 본다
            }
            addJudged(s, j, mark + (restoreFailed ? RESTORE_FAILED_MARK : ""));
            if (restoreFailed) {
                abort("선행 원복 실패");
            } else if (!back) {
                abort("baseline 미복귀");
            }
        }

        /** 주입 자체가 실패한 뒤의 경계: 잔존·baseline 복귀를 확인한다. */
        private void boundary() {
            Verification vc = env.injector().verifyClean(dep);
            if (vc == Verification.ACTIVE) {
                abort("선행 원복 실패");
            } else if (!env.awaitBaseline(stim, baseline.status(), 30)) {
                abort(vc == Verification.UNVERIFIED ? "선행 원복 실패" : "baseline 미복귀");
            }
        }

        private void abort(String reason) {
            abort = reason;
            env.discard();
        }

        /** 원복을 한 번만 시도하는 핸들 래퍼(예외 경로와 정상 경로가 겹쳐도 두 번 원복하지 않는다). */
        private static final class OnceHandle {
            private final FaultHandle h;
            private Boolean result;

            OnceHandle(FaultHandle h) {
                this.h = h;
            }

            Verification verifyActive() {
                return h.verifyActive();
            }

            boolean closeQuietly() {
                if (result == null) {
                    try {
                        h.close();
                        result = true;
                    } catch (RestoreFailedException e) {
                        result = false;
                    }
                }
                return result;
            }
        }

        private FaultSpec spec(ScenarioId s) {
            return switch (s) {
                case S1, S5 -> FaultSpec.down(dep);
                case S1b -> FaultSpec.blackhole(dep);
                case S2 -> FaultSpec.latency(dep, 3000);
                case S3 -> FaultSpec.reset(dep);
                case S4 -> FaultSpec.latency(dep, 2000);
                case S7 -> FaultSpec.callError(dep);
                case S8 -> FaultSpec.latency(dep, 300);
                default -> throw new IllegalStateException(s.toString());
            };
        }

        private void addJudged(ScenarioId s, ScenarioJudge.Judgement j, String suffix) {
            add(s, j.minMet() ? Verdict.PASS : Verdict.RED, j.minMet(), j.idealMet(), j.evidence() + suffix);
        }

        /** 측정 중이면 시도로 모으고, 아니면 셀을 바로 남긴다. */
        private void add(ScenarioId s, Verdict v, boolean min, boolean ideal, String evidence) {
            if (attempts != null) {
                attempts.add(attempt(s, v, min, ideal, evidence));
                return;
            }
            cells.add(cell(unit, s, v, min, ideal, evidence, env.imageId(), env.sourceRev(), ctx));
        }

        private Attempt attempt(ScenarioId s, Verdict v, boolean min, boolean ideal, String evidence) {
            if (lastPool != null) {
                return Attempt.pool(v, min, ideal, lastPool.responded(), lastPool.total(), lastPool.maxMs(),
                        AttemptAggregation.boundary(s, lastPool.maxMs(), true, probeSec), evidence);
            }
            if (lastRecovered != null) {
                return Attempt.recovery(v, min, ideal, lastRecovered, evidence);
            }
            if (lastProbe != null) {
                String status = lastProbe.timedOut() ? "TIMEOUT"
                        : lastProbe.connectionRefused() ? "CONN_ERROR" : String.valueOf(lastProbe.status());
                return Attempt.http(v, min, ideal, status, lastProbe.ms(),
                        AttemptAggregation.boundary(s, lastProbe.ms(), lastProbe.responded(), probeSec), evidence);
            }
            return new Attempt(v, min, ideal, "-", null, null, null, null, null, false, evidence);
        }

        private void journal(ScenarioId s, FaultKind kind, long injectMs, long recoverMs, Verification va,
                             Verification vc, String error) {
            recordInjection(ctx, env.injector(), unit.target().name(), s, kind, injectMs, recoverMs, va, vc, error,
                    dep, unit.wiring(), attempts == null ? 1 : attemptNo);
        }

        private static long ms(long t0) {
            return (System.nanoTime() - t0) / 1_000_000;
        }
    }
}
