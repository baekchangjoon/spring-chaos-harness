package com.chaos.scenario;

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
import com.chaos.report.Cell;
import com.chaos.report.Journal;
import com.chaos.report.RunContext;
import com.chaos.report.Verdict;
import com.chaos.support.Dependency;
import com.chaos.support.HttpProbe;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 실행 단위 1개의 시나리오를 순서대로 돌리며 원복·판정 규칙(설계 5.3 규칙표, 5.14-12)을 강제한다.
 * 판정식은 {@link ScenarioJudge} 에 있고 이 클래스는 언제 판정하고 언제 판정하지 않을지만 정한다.
 */
public final class ScenarioRunner {

    static final String UNVERIFIED_MARK = " (주입 미검증)";
    static final String RESTORE_FAILED_MARK = " restore-failed";

    private ScenarioRunner() {
    }

    public static List<Cell> run(RunUnit unit, ScenarioEnv env, RunContext ctx) {
        return new Run(unit, env, ctx).run();
    }

    /** 리포트 실행의 주입 1건을 저널에 남긴다. SPI 주입을 하는 모든 시나리오 클래스가 이걸 쓴다(REQ-036). */
    public static void recordInjection(RunContext ctx, FaultInjector injector, String target, ScenarioId s,
                                       FaultKind kind, long injectMs, long recoverMs, Verification va,
                                       Verification vc, String error) {
        ctx.journal().append(new Journal.JournalEntry(ctx.runId(), ctx.harnessSha(), injector.name(), target,
                s.id(), kind, injectMs, recoverMs, va, vc, error, "report"));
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
        final String stim;
        final Dependency dep;
        final List<Cell> cells = new ArrayList<>();
        HttpProbe.Result baseline;
        String abort; // null 이 아니면 남은 시나리오는 INVALID(abort)

        Run(RunUnit unit, ScenarioEnv env, RunContext ctx) {
            this.unit = unit;
            this.env = env;
            this.ctx = ctx;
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
                    addJudged(ScenarioId.S0, ScenarioJudge.s0(env.probe(stim, 15)), "");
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
                r = env.probe(stim, 15);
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
            FaultInjector inj = env.injector();
            FaultKind kind = s.requiredFault().orElseThrow();
            if (!inj.supported(dep).contains(kind)) {
                add(s, Verdict.NS, false, false, "N/S: " + inj.name() + " 은(는) " + kind + " 미지원");
                return;
            }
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
                boolean restored = h.closeQuietly();
                add(s, Verdict.INVALID, false, false, "INVALID(주입 실패: verifyActive=INACTIVE)");
                Verification vc = restored ? inj.verifyClean(dep) : Verification.ACTIVE;
                journal(s, kind, injectMs, 0, va, vc, "verifyActive=INACTIVE");
                if (!restored || vc == Verification.ACTIVE) {
                    abort("선행 원복 실패");
                }
                return;
            }
            String mark = va == Verification.UNVERIFIED ? UNVERIFIED_MARK : "";

            ScenarioJudge.Judgement j;
            Boolean recovered = null;
            boolean restored = true;
            long r0;
            switch (s) {
                case S1, S1b -> j = ScenarioJudge.s1(env.probe(stim, 15), baseline);
                case S7 -> j = ScenarioJudge.s7(env.probe(stim, 15), baseline);
                case S2 -> j = ScenarioJudge.s2(env.probe(stim, 40), baseline);
                case S3 -> j = ScenarioJudge.s3(env.probe(stim, 15), baseline);
                case S4 -> j = ScenarioJudge.s4(env.concurrent(stim, 15, 30));
                case S5 -> {
                    env.probe(stim, 10); // degraded 상태 통과
                    r0 = System.nanoTime();
                    restored = h.closeQuietly();
                    recovered = restored && env.awaitBaseline(stim, baseline.status(), 30);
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
                default -> throw new IllegalStateException(s.toString());
            };
        }

        private void addJudged(ScenarioId s, ScenarioJudge.Judgement j, String suffix) {
            add(s, j.minMet() ? Verdict.PASS : Verdict.RED, j.minMet(), j.idealMet(), j.evidence() + suffix);
        }

        private void add(ScenarioId s, Verdict v, boolean min, boolean ideal, String evidence) {
            cells.add(cell(unit, s, v, min, ideal, evidence, env.imageId(), env.sourceRev(), ctx));
        }

        private void journal(ScenarioId s, FaultKind kind, long injectMs, long recoverMs, Verification va,
                             Verification vc, String error) {
            recordInjection(ctx, env.injector(), unit.target().name(), s, kind, injectMs, recoverMs, va, vc, error);
        }

        private static long ms(long t0) {
            return (System.nanoTime() - t0) / 1_000_000;
        }
    }
}
