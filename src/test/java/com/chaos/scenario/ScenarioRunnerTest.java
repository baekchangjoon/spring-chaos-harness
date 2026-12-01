package com.chaos.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.DbConfig;
import com.chaos.config.Dependencies;
import com.chaos.config.Domain;
import com.chaos.config.TargetConfig;
import com.chaos.config.Visibility;
import com.chaos.config.Wiring;
import com.chaos.injector.FaultHandle;
import com.chaos.injector.FaultInjector;
import com.chaos.injector.FaultKind;
import com.chaos.injector.FaultSpec;
import com.chaos.injector.InjectionPoint;
import com.chaos.injector.RestoreFailedException;
import com.chaos.injector.Verification;
import com.chaos.plan.RunUnit;
import com.chaos.plan.ScenarioId;
import com.chaos.report.Cell;
import com.chaos.report.Journal;
import com.chaos.report.RunContext;
import com.chaos.report.Verdict;
import com.chaos.support.DbKind;
import com.chaos.support.Dependency;
import com.chaos.support.HttpProbe;
import com.chaos.support.Unit;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class ScenarioRunnerTest {

    static final RunContext CTX = RunContext.of("20261130-000000-0000", "sha", Journal.NOOP);

    static TargetConfig target(String lockTable) {
        return new TargetConfig("svc", "img", 8080, "p", "/h", "/b", "/s",
                new DbConfig(DbKind.MYSQL, "s", lockTable), Map.of(), Dependencies.NONE, null, null, Visibility.PUBLIC);
    }

    static RunUnit unit(String lockTable, ScenarioId... s) {
        return new RunUnit(target(lockTable), "fake", Wiring.PROXIED, Domain.DB, List.of(s));
    }

    /** 설정 가능한 가짜 주입기. */
    static class FakeInjector implements FaultInjector {
        Set<FaultKind> supported = EnumSet.allOf(FaultKind.class);
        Verification active = Verification.ACTIVE;
        boolean throwOnVerifyActive;
        Verification clean = Verification.INACTIVE;
        int failCloseOn = -1; // n 번째 close 에서 실패(1부터)
        boolean throwOnVerifyClean;
        int injects;
        FaultSpec lastSpec;
        int closes;
        int cleanChecks;

        @Override
        public String name() {
            return "fake";
        }

        @Override
        public InjectionPoint injectionPoint() {
            return InjectionPoint.NETWORK_PROXY;
        }

        @Override
        public Set<FaultKind> supported(Dependency dep) {
            return supported;
        }

        @Override
        public FaultHandle inject(FaultSpec spec) {
            injects++;
            lastSpec = spec;
            return new FaultHandle() {
                @Override
                public Verification verifyActive() {
                    if (throwOnVerifyActive) {
                        throw new IllegalStateException("verify boom");
                    }
                    return active;
                }

                @Override
                public void close() {
                    closes++;
                    if (closes == failCloseOn) {
                        throw new RestoreFailedException("boom", null);
                    }
                }
            };
        }

        @Override
        public Verification verifyClean(Dependency dep) {
            cleanChecks++;
            if (throwOnVerifyClean) {
                throw new IllegalStateException("clean boom");
            }
            return clean;
        }
    }

    /** 가짜 환경. baseline 은 200 응답, 시나리오 프로브는 503 응답. */
    static class FakeEnv implements ScenarioEnv {
        final FakeInjector injector;
        HttpProbe.Result baseline = new HttpProbe.Result(200, 5, false, null, 10);
        Deque<Boolean> awaits = new ArrayDeque<>();
        int probes;
        boolean discarded;

        FakeEnv(FakeInjector injector) {
            this.injector = injector;
        }

        @Override
        public HttpProbe.Result probe(String path, int sec) {
            probes++;
            return probes == 1 ? baseline : new HttpProbe.Result(503, 10, false, null, 17);
        }

        @Override
        public boolean awaitBaseline(String path, int status, int sec) {
            return awaits.isEmpty() || awaits.poll();
        }

        @Override
        public HttpProbe.PoolResult concurrent(String path, int n, int sec) {
            return new HttpProbe.PoolResult(n, n, 100);
        }

        @Override
        public AutoCloseable holdTableLock(String table) {
            return () -> { };
        }

        @Override
        public FaultInjector injector() {
            return injector;
        }

        @Override
        public String imageId() {
            return "img-id";
        }

        @Override
        public String sourceRev() {
            return "rev";
        }

        @Override
        public void discard() {
            discarded = true;
        }
    }

    static List<Cell> run(RunUnit u, FakeEnv env) {
        return ScenarioRunner.run(u, env, CTX);
    }

    @Test
    @DisplayName("REQ-032: 시나리오가 요구하는 장애를 주입기가 지원하지 않으면 프로브 없이 N/S")
    void unsupportedRecordsNs() {
        FakeInjector inj = new FakeInjector();
        inj.supported = EnumSet.of(FaultKind.DOWN_BLACKHOLE);
        FakeEnv env = new FakeEnv(inj);
        List<Cell> cells = run(unit(null, ScenarioId.S1, ScenarioId.S1b), env);
        assertThat(cells).extracting(Cell::verdict).containsExactly(Verdict.NS, Verdict.PASS);
        assertThat(inj.injects).isEqualTo(1);
        assertThat(cells.get(0).evidence()).startsWith("N/S");
    }

    @Test
    @DisplayName("REQ-033: lockTable 이 없으면 S6 은 N/A(pass 아님)")
    void notApplicableRecordsNa() {
        List<Cell> cells = run(unit(null, ScenarioId.S6), new FakeEnv(new FakeInjector()));
        assertThat(cells).singleElement().satisfies(c -> {
            assertThat(c.verdict()).isEqualTo(Verdict.NA);
            assertThat(c.injector()).isEqualTo("jdbc-side");
        });
    }

    @Test
    @DisplayName("REQ-034: 주입 직후 INACTIVE 면 프로브 없이 INVALID(주입 실패), 그래도 close 한다")
    void injectionInactiveRecordsInvalid() {
        FakeInjector inj = new FakeInjector();
        inj.active = Verification.INACTIVE;
        FakeEnv env = new FakeEnv(inj);
        List<Cell> cells = run(unit(null, ScenarioId.S1), env);
        assertThat(cells).singleElement().satisfies(c -> {
            assertThat(c.verdict()).isEqualTo(Verdict.INVALID);
            assertThat(c.evidence()).contains("주입 실패");
        });
        assertThat(env.probes).as("baseline 1회만").isEqualTo(1);
        assertThat(inj.closes).isEqualTo(1);
        assertThat(inj.cleanChecks).as("INACTIVE 여도 verifyClean 수행").isEqualTo(1);
    }

    @Test
    @DisplayName("REQ-036: INACTIVE 경로도 경계 규칙을 따른다 — 잔존 없어도 baseline 미복귀면 남은 시나리오는 INVALID(baseline 미복귀)")
    void inactiveChecksCleanAndBaseline() {
        FakeInjector inj = new FakeInjector();
        inj.active = Verification.INACTIVE;
        FakeEnv env = new FakeEnv(inj);
        env.awaits.add(false);
        List<Journal.JournalEntry> rows = new java.util.ArrayList<>();
        RunContext ctx = RunContext.of("20261130-000000-0000", "sha", rows::add);
        List<Cell> cells = ScenarioRunner.run(unit(null, ScenarioId.S1, ScenarioId.S2), env, ctx);
        assertThat(rows.get(0).verifyClean()).isEqualTo(Verification.INACTIVE);
        assertThat(cells.get(1).evidence()).isEqualTo("INVALID(baseline 미복귀)");
        assertThat(env.discarded).isTrue();
    }

    @Test
    @DisplayName("REQ-079: INACTIVE 뒤 verifyClean 이 예외를 내도 시도는 1개만 남고(반복 수 초과 없음) 남은 시나리오는 INVALID")
    void inactiveVerifyCleanExceptionKeepsOneAttempt() {
        FakeInjector inj = new FakeInjector();
        inj.active = Verification.INACTIVE;
        inj.throwOnVerifyClean = true;
        FakeEnv env = new FakeEnv(inj);
        List<Cell> cells = ScenarioRunner.run(new RunUnit(target(null), "fake", Wiring.PROXIED, Domain.DB,
                List.of(ScenarioId.S2, ScenarioId.S3), Map.of(ScenarioId.S2, 1)), env, CTX, true);
        assertThat(cells.get(0).attempts()).hasSize(1);
        assertThat(cells.get(0).evidence()).contains("verifyActive=INACTIVE");
        assertThat(inj.closes).isEqualTo(1);
        assertThat(cells.get(1).evidence()).isEqualTo("INVALID(선행 원복 실패)");
    }

    @Test
    @DisplayName("REQ-034: UNVERIFIED 면 판정하고 근거에 (주입 미검증)")
    void unverifiedAppendsMarker() {
        FakeInjector inj = new FakeInjector();
        inj.active = Verification.UNVERIFIED;
        List<Cell> cells = run(unit(null, ScenarioId.S1), new FakeEnv(inj));
        assertThat(cells.get(0).verdict()).isEqualTo(Verdict.PASS);
        assertThat(cells.get(0).evidence()).endsWith("(주입 미검증)");
    }

    @Test
    @DisplayName("REQ-035: 원복 실패면 측정 셀은 유지 + restore-failed, 남은 시나리오는 INVALID, 스택 폐기")
    void restoreFailureKeepsMeasuredAndInvalidatesRest() {
        FakeInjector inj = new FakeInjector();
        inj.failCloseOn = 2;
        FakeEnv env = new FakeEnv(inj);
        List<Cell> cells = run(unit(null, ScenarioId.S1, ScenarioId.S2, ScenarioId.S3, ScenarioId.S5), env);
        assertThat(cells).extracting(Cell::verdict)
                .containsExactly(Verdict.PASS, Verdict.PASS, Verdict.INVALID, Verdict.INVALID);
        assertThat(cells.get(1).evidence()).endsWith("restore-failed");
        assertThat(cells.get(2).evidence()).isEqualTo("INVALID(선행 원복 실패)");
        assertThat(inj.injects).isEqualTo(2);
        assertThat(env.discarded).isTrue();
    }

    @Test
    @DisplayName("REQ-035: verifyClean UNVERIFIED 인데 baseline 미복귀면 원복 실패와 같이 처리")
    void unverifiedCleanWithoutBaselineTreatedAsRestoreFailure() {
        FakeInjector inj = new FakeInjector();
        inj.clean = Verification.UNVERIFIED;
        FakeEnv env = new FakeEnv(inj);
        env.awaits.add(false);
        List<Cell> cells = run(unit(null, ScenarioId.S1, ScenarioId.S2), env);
        assertThat(cells.get(0).evidence()).endsWith("restore-failed");
        assertThat(cells.get(1).evidence()).isEqualTo("INVALID(선행 원복 실패)");
        assertThat(env.discarded).isTrue();
    }

    @Test
    @DisplayName("REQ-036: 주입 잔존은 없는데 baseline 미복귀면 남은 시나리오는 INVALID(baseline 미복귀)")
    void baselineNotRecoveredInvalidatesRest() {
        FakeInjector inj = new FakeInjector();
        FakeEnv env = new FakeEnv(inj);
        env.awaits.add(false);
        List<Cell> cells = run(unit(null, ScenarioId.S1, ScenarioId.S2), env);
        assertThat(cells.get(0).evidence()).doesNotContain("restore-failed");
        assertThat(cells.get(1).evidence()).isEqualTo("INVALID(baseline 미복귀)");
        assertThat(env.discarded).isTrue();
    }

    @Test
    @DisplayName("REQ-061: baseline 확립 실패면 계획된 모든 셀이 INVALID(baseline 실패)")
    void baselineFailureRecordsInvalid() {
        FakeInjector inj = new FakeInjector();
        FakeEnv env = new FakeEnv(inj);
        env.baseline = new HttpProbe.Result(HttpProbe.Result.TIMEOUT, 10000, true, "HttpTimeout", 0);
        List<Cell> cells = run(unit("t", ScenarioId.S1, ScenarioId.S6), env);
        assertThat(cells).extracting(Cell::verdict).containsOnly(Verdict.INVALID);
        assertThat(cells).extracting(Cell::evidence).containsOnly("INVALID(baseline 실패)");
        assertThat(inj.injects).isZero();
    }

    @Test
    @DisplayName("셀은 계획 규칙의 injector/wiring 과 출처 메타를 갖는다")
    void cellsCarryProvenance() {
        List<Cell> cells = run(unit("t", ScenarioId.S1, ScenarioId.S6), new FakeEnv(new FakeInjector()));
        assertThat(cells.get(0).injector()).isEqualTo("fake");
        assertThat(cells.get(1).injector()).isEqualTo("jdbc-side");
        assertThat(cells).allSatisfy(c -> {
            assertThat(c.runId()).isEqualTo(CTX.runId());
            assertThat(c.imageId()).isEqualTo("img-id");
            assertThat(c.sourceRev()).isEqualTo("rev");
            assertThat(c.harnessSha()).isEqualTo("sha");
            assertThat(c.timestamp()).isNotBlank();
        });
    }

    @Test
    @DisplayName("REQ-036: 주입한 시나리오마다 저널에 verifyClean 을 남기고, 다른 시나리오 클래스도 같은 기록 수단을 쓴다")
    void journalRecordsEachInjection() {
        java.util.List<Journal.JournalEntry> rec = new java.util.ArrayList<>();
        RunContext ctx = RunContext.of("20261130-000000-0001", "sha", rec::add);
        FakeInjector inj = new FakeInjector();
        ScenarioRunner.run(unit(null, ScenarioId.S1, ScenarioId.S2), new FakeEnv(inj), ctx);
        assertThat(rec).extracting(Journal.JournalEntry::scenarioId).containsExactly("S1", "S2");
        assertThat(rec).allSatisfy(e -> assertThat(e.verifyClean()).isEqualTo(Verification.INACTIVE));

        rec.clear();
        ScenarioRunner.recordInjection(ctx, inj, "analytics", ScenarioId.K2, FaultKind.DOWN_REFUSE, 1, 2,
                Verification.ACTIVE, Verification.INACTIVE, null);
        assertThat(rec).singleElement().satisfies(e -> {
            assertThat(e.scenarioId()).isEqualTo("K2");
            assertThat(e.source()).isEqualTo("report");
        });
    }

    @Test
    @DisplayName("REQ-035: 주입 성공 뒤 확인 단계에서 예외가 나도 핸들을 원복하고 INVALID 로 남긴 뒤 중단한다")
    void exceptionAfterInjectStillRestores() {
        FakeInjector inj = new FakeInjector();
        inj.throwOnVerifyActive = true;
        FakeEnv env = new FakeEnv(inj);
        List<Cell> cells = run(unit(null, ScenarioId.S1, ScenarioId.S2), env);
        assertThat(inj.closes).as("핸들 원복").isEqualTo(1);
        assertThat(cells).extracting(Cell::verdict).containsExactly(Verdict.INVALID, Verdict.INVALID);
        assertThat(cells.get(0).evidence()).contains("verify boom");
        assertThat(env.discarded).isTrue();
    }

    @Test
    @DisplayName("REQ-028: 같은 관측을 내는 두 주입기로 같은 단위를 돌리면 셀 판정(verdict·minMet·idealMet)이 같다")
    void sameObservationSameVerdictAcrossInjectors() {
        FakeInjector a = new FakeInjector();
        FakeInjector b = new FakeInjector() {
            @Override
            public String name() {
                return "other";
            }
        };
        List<Cell> ca = run(unit(null, ScenarioId.S1, ScenarioId.S2, ScenarioId.S3, ScenarioId.S4, ScenarioId.S5), new FakeEnv(a));
        List<Cell> cb = run(unit(null, ScenarioId.S1, ScenarioId.S2, ScenarioId.S3, ScenarioId.S4, ScenarioId.S5), new FakeEnv(b));
        assertThat(cb).extracting(Cell::verdict, Cell::minMet, Cell::idealMet)
                .isEqualTo(ca.stream().map(c -> org.assertj.core.groups.Tuple.tuple(c.verdict(), c.minMet(), c.idealMet())).toList());
        assertThat(cb).extracting(Cell::evidence).isEqualTo(ca.stream().map(Cell::evidence).toList());
    }

    @Test
    @DisplayName("REQ-077: S0 은 주입하지 않고 단위의 주입기·배선으로 셀을 남기며 저널 행이 없다")
    void s0NoInjection() {
        FakeInjector inj = new FakeInjector();
        List<Journal.JournalEntry> rows = new java.util.ArrayList<>();
        RunContext ctx = RunContext.of("20261130-000000-0000", "sha", rows::add);
        List<Cell> cells = ScenarioRunner.run(unit(null, ScenarioId.S0), new FakeEnv(inj), ctx);
        assertThat(inj.injects).isZero();
        assertThat(rows).isEmpty();
        assertThat(cells).singleElement().satisfies(c -> {
            assertThat(c.injector()).isEqualTo("fake");
            assertThat(c.wiring()).isEqualTo(Wiring.PROXIED);
            assertThat(c.verdict()).isEqualTo(Verdict.PASS);
            assertThat(c.evidence()).startsWith("status=503 (10ms");
        });
    }

    @Test
    @DisplayName("REQ-076: S7 은 CALL_ERROR 로 주입하고 15초 프로브로 판정하며, 미지원이면 NS")
    void s7CallError() {
        FakeInjector inj = new FakeInjector();
        List<Integer> timeouts = new java.util.ArrayList<>();
        FakeEnv env = new FakeEnv(inj) {
            @Override
            public HttpProbe.Result probe(String path, int sec) {
                timeouts.add(sec);
                return super.probe(path, sec);
            }
        };
        List<Cell> cells = ScenarioRunner.run(unit(null, ScenarioId.S7), env, CTX);
        assertThat(inj.injects).isEqualTo(1);
        assertThat(timeouts.get(1)).isEqualTo(15);
        assertThat(cells.get(0).verdict()).isEqualTo(Verdict.PASS);
        assertThat(cells.get(0).idealMet()).isTrue();

        FakeInjector none = new FakeInjector();
        none.supported = EnumSet.complementOf(EnumSet.of(FaultKind.CALL_ERROR));
        assertThat(ScenarioRunner.run(unit(null, ScenarioId.S7), new FakeEnv(none), CTX).get(0).verdict())
                .isEqualTo(Verdict.NS);
    }

    @Test
    @DisplayName("설정 defaults.probeTimeoutSeconds 가 판정 프로브(S0·S1·S1b·S3·S6·S7) 타임아웃으로 쓰이고, S2(40초)·baseline(10초)은 그대로다")
    void probeTimeoutFromConfig() {
        List<Integer> timeouts = new java.util.ArrayList<>();
        FakeEnv env = new FakeEnv(new FakeInjector()) {
            @Override
            public HttpProbe.Result probe(String path, int sec) {
                timeouts.add(sec);
                return super.probe(path, sec);
            }
        };
        ScenarioRunner.run(unit("t", ScenarioId.S0, ScenarioId.S1, ScenarioId.S1b, ScenarioId.S2, ScenarioId.S3,
                ScenarioId.S6, ScenarioId.S7), env, CTX, false, 7);
        assertThat(timeouts).containsExactly(10, 7, 7, 7, 40, 7, 7, 7);
    }

    @Test
    @DisplayName("defaults.probeTimeoutSeconds 는 경계 표식 기준(90%)에도 쓰인다")
    void probeTimeoutDrivesBoundary() {
        java.util.function.IntFunction<Boolean> boundaryWith = probeSec -> {
            FakeEnv env = new FakeEnv(new FakeInjector()) {
                @Override
                public HttpProbe.Result probe(String path, int sec) {
                    probes++;
                    return probes == 1 ? baseline : new HttpProbe.Result(503, 6400, false, null, 17);
                }
            };
            List<Cell> cells = ScenarioRunner.run(unit("t", ScenarioId.S1), env, CTX, true, probeSec);
            return cells.get(0).attempts().get(0).boundary();
        };
        assertThat(boundaryWith.apply(7)).as("6400ms >= 7s*90%").isTrue();
        assertThat(boundaryWith.apply(15)).as("6400ms < 15s*90%").isFalse();
    }

    // ------------------------------------------------------------ 2단계 반복(REQ-079~081, 071)

    static RunUnit repeated(ScenarioId s, int n) {
        return new RunUnit(target(null), "fake", Wiring.PROXIED, Domain.DB, List.of(s), Map.of(s, n));
    }

    @Test
    @DisplayName("REQ-081: 반복 3회면 시도마다 저널 행 1개(attempt·domain·wiring·verifyMode)와 attempts 3개")
    void repeatWritesOneRowPerAttempt() {
        FakeInjector inj = new FakeInjector();
        List<Journal.JournalEntry> rows = new java.util.ArrayList<>();
        RunContext ctx = RunContext.of("20261130-000000-0000", "sha", rows::add);
        List<Cell> cells = ScenarioRunner.run(repeated(ScenarioId.S2, 3), new FakeEnv(inj), ctx, true);
        assertThat(rows).extracting(Journal.JournalEntry::attempt).containsExactly(1, 2, 3);
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.domain()).isEqualTo("DB");
            assertThat(r.wiring()).isEqualTo("proxied");
            assertThat(r.verifyMode()).isEqualTo("independent");
        });
        assertThat(cells).singleElement().satisfies(c -> {
            assertThat(c.attempts()).hasSize(3);
            assertThat(c.attempts().get(0).status()).isEqualTo("503");
            assertThat(c.flaky()).isFalse();
        });
    }

    @Test
    @DisplayName("REQ-079: 2번째 시도에서 원복 실패면 남은 시도를 돌리지 않고 이후 시나리오는 INVALID")
    void abortStopsRemainingAttempts() {
        FakeInjector inj = new FakeInjector();
        inj.failCloseOn = 2;
        List<Cell> cells = ScenarioRunner.run(new RunUnit(target(null), "fake", Wiring.PROXIED, Domain.DB,
                List.of(ScenarioId.S2, ScenarioId.S3), Map.of(ScenarioId.S2, 3)), new FakeEnv(inj), CTX, true);
        assertThat(cells.get(0).attempts()).hasSize(2);
        assertThat(cells.get(1).verdict()).isEqualTo(Verdict.INVALID);
        assertThat(cells.get(1).evidence()).contains("선행 원복 실패");
    }

    @Test
    @DisplayName("REQ-071: prepare 실패면 SPI 셀은 INVALID(준비 실패)이고 inject 하지 않으며 S0 은 측정된다")
    void prepareFailureInvalidatesSpiCells() {
        FakeInjector inj = new FakeInjector() {
            @Override
            public java.util.Optional<String> prepareFailure() {
                return java.util.Optional.of("prepare exit 3");
            }
        };
        List<Cell> cells = ScenarioRunner.run(unit(null, ScenarioId.S0, ScenarioId.S1, ScenarioId.S2),
                new FakeEnv(inj), CTX);
        assertThat(inj.injects).isZero();
        assertThat(cells.get(0).verdict()).isEqualTo(Verdict.PASS);
        assertThat(cells.subList(1, 3)).allSatisfy(c -> {
            assertThat(c.verdict()).isEqualTo(Verdict.INVALID);
            assertThat(c.evidence()).contains("준비 실패").contains("prepare exit 3");
        });
    }

    @Test
    @DisplayName("REQ-079: 반복 설정이 걸린 NS 시나리오는 attempts 없이 NS 1개, 저널 0행")
    void nsSkipsAttempts() {
        FakeInjector inj = new FakeInjector();
        inj.supported = EnumSet.of(FaultKind.LATENCY);
        List<Journal.JournalEntry> rows = new java.util.ArrayList<>();
        RunContext ctx = RunContext.of("20261130-000000-0000", "sha", rows::add);
        List<Cell> cells = ScenarioRunner.run(repeated(ScenarioId.S1b, 3), new FakeEnv(inj), ctx, true);
        assertThat(cells).singleElement().satisfies(c -> {
            assertThat(c.verdict()).isEqualTo(Verdict.NS);
            assertThat(c.attempts()).isNull();
        });
        assertThat(inj.injects).isZero();
        assertThat(rows).isEmpty();
    }

    @Test
    @DisplayName("REQ-079: 비교 저장소면 반복 1 셀(S0 포함)도 attempts 1개, gap 저장소면 attempts 없음")
    void attemptsAlwaysForCompareStore() {
        List<Cell> compare = ScenarioRunner.run(unit(null, ScenarioId.S0, ScenarioId.S1), new FakeEnv(new FakeInjector()),
                CTX, true);
        assertThat(compare).allSatisfy(c -> assertThat(c.attempts()).hasSize(1));
        assertThat(compare.get(0).attempts().get(0).elapsedMs()).isEqualTo(10L);
        List<Cell> gap = ScenarioRunner.run(unit(null, ScenarioId.S0, ScenarioId.S1), new FakeEnv(new FakeInjector()),
                CTX, false);
        assertThat(gap).allSatisfy(c -> {
            assertThat(c.attempts()).isNull();
            assertThat(c.flaky()).isNull();
        });
    }

    @Test
    @DisplayName("REQ-117: S8 은 latency(DB, 300) 으로 주입하고 probeSec 프로브로 판정한다(응답 & 상태 < 500 이면 이상)")
    void s8Latency300() {
        FakeInjector inj = new FakeInjector();
        List<Integer> timeouts = new java.util.ArrayList<>();
        FakeEnv env = new FakeEnv(inj) {
            @Override
            public HttpProbe.Result probe(String path, int sec) {
                timeouts.add(sec);
                probes++;
                return probes == 1 ? baseline : new HttpProbe.Result(200, 4000, false, null, 17);
            }
        };
        List<Cell> cells = ScenarioRunner.run(unit(null, ScenarioId.S8), env, CTX, true, 15);
        assertThat(inj.lastSpec).isEqualTo(FaultSpec.latency(Dependency.DB, 300));
        assertThat(timeouts).containsExactly(10, 15);
        assertThat(cells).singleElement().satisfies(c -> {
            assertThat(c.verdict()).isEqualTo(Verdict.PASS);
            assertThat(c.idealMet()).isTrue();
            assertThat(c.evidence()).startsWith("status=200 (4000ms");
        });
    }

    // ------------------------------------------------------------ 3단계 자원 시도(REQ-118~124)

    static final ServiceState ALIVE = new ServiceState("t0", 0, true, false);

    static RunUnit resUnit(Map<ScenarioId, Integer> repeat, ScenarioId... s) {
        return new RunUnit(target(null), "res", Wiring.NA, Domain.SERVICE, List.of(s), repeat);
    }

    /** 자원 시도용 가짜 env: 호출 순서를 events 에 남기고, 지정한 이벤트 직후 컨테이너 상태를 바꾼다. */
    static class ResEnv implements ScenarioEnv {
        final List<String> events = new java.util.ArrayList<>();
        final ResInjector injector = new ResInjector(this);
        ServiceState state = ALIVE;
        String killOn; // 이 이벤트 직후 컨테이너가 멈춘다(stateOn 이 있으면 그 상태로 바뀐다)
        ServiceState stateOn;
        int killOnProbe = -1; // n 번째 probe 직후 컨테이너가 멈춘다(1부터, 1 = 단위 baseline)
        String throwOn; // 이 이벤트에서 예외(상태 변경 뒤)
        int throwOnProbe = -1;
        Deque<Optional<Load>> loads = new ArrayDeque<>();
        Optional<Load> load = Optional.of(new Load(98.0, 701));
        long probeMs = 100;
        Deque<Boolean> restoreResults = new ArrayDeque<>();
        final List<Boolean> interruptedDuring = new java.util.ArrayList<>();
        int probes;
        boolean discarded;

        void event(String e) {
            events.add(e);
            if (e.equals(killOn)) {
                state = stateOn != null ? stateOn : new ServiceState(state.startedAt(), state.restartCount(), false, false);
            }
            if (e.equals(throwOn)) {
                throw new IllegalStateException(e + " boom");
            }
        }

        @Override
        public HttpProbe.Result probe(String path, int sec) {
            probes++;
            events.add("probe");
            if (probes == killOnProbe) {
                state = new ServiceState(state.startedAt(), state.restartCount(), false, false);
            }
            if (probes == throwOnProbe) {
                throw new IllegalStateException("probe boom");
            }
            return new HttpProbe.Result(200, probes <= 2 ? 20 : probeMs, false, null, 17);
        }

        @Override
        public boolean awaitBaseline(String path, int status, int sec) {
            events.add("await:" + sec);
            return true;
        }

        @Override
        public HttpProbe.PoolResult concurrent(String path, int n, int sec) {
            throw new UnsupportedOperationException();
        }

        @Override
        public AutoCloseable holdTableLock(String table) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FaultInjector injector() {
            return injector;
        }

        @Override
        public String imageId() {
            return "img-id";
        }

        @Override
        public String sourceRev() {
            return "rev";
        }

        @Override
        public void discard() {
            discarded = true;
        }

        @Override
        public void applyLimit(ResourceLimit l) {
            event("applyLimit:" + l);
        }

        @Override
        public boolean restoreLimit(ResourceLimit l) {
            interruptedDuring.add(Thread.currentThread().isInterrupted());
            event("restoreLimit:" + l);
            if (!state.running()) {
                // 멈춘 컨테이너는 start 한다 — 재기동이라 StartedAt 이 바뀐다
                state = new ServiceState("t-restart", state.restartCount(), true, state.oomKilled());
            }
            return restoreResults.isEmpty() || restoreResults.poll();
        }

        @Override
        public ServiceState serviceState() {
            event("state");
            return state;
        }

        @Override
        public Optional<Load> observeLoad() {
            event("observe");
            return loads.isEmpty() ? load : loads.poll();
        }
    }

    /** SERVICE 대상 자원 종류만 지원하는 가짜 주입기. */
    static class ResInjector implements FaultInjector {
        final ResEnv env;
        final List<FaultSpec> specs = new java.util.ArrayList<>();
        Verification active = Verification.ACTIVE;
        Verification clean = Verification.INACTIVE;
        Deque<Verification> cleans = new ArrayDeque<>(); // 비어 있지 않으면 verifyClean 이 차례로 돌려준다
        boolean interruptOnVerify;

        ResInjector(ResEnv env) {
            this.env = env;
        }

        @Override
        public String name() {
            return "res";
        }

        @Override
        public InjectionPoint injectionPoint() {
            return InjectionPoint.CONTAINER_RUNTIME;
        }

        @Override
        public Set<FaultKind> supported(Dependency dep) {
            return dep == Dependency.SERVICE ? EnumSet.of(FaultKind.CPU_SATURATE, FaultKind.MEM_PRESSURE)
                    : EnumSet.noneOf(FaultKind.class);
        }

        @Override
        public FaultHandle inject(FaultSpec spec) {
            specs.add(spec);
            env.event("inject");
            return new FaultHandle() {
                @Override
                public Verification verifyActive() {
                    env.event("verifyActive");
                    if (interruptOnVerify) {
                        // CommandInjector 처럼 인터럽트 표식을 다시 세우고 예외를 낸다
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("인터럽트됨");
                    }
                    return active;
                }

                @Override
                public void close() {
                    env.interruptedDuring.add(Thread.currentThread().isInterrupted());
                    env.event("recover");
                }
            };
        }

        @Override
        public Verification verifyClean(Dependency dep) {
            env.event("verifyClean");
            return cleans.isEmpty() ? clean : cleans.poll();
        }
    }

    static List<Cell> runRes(RunUnit u, ResEnv env) {
        return ScenarioRunner.run(u, env, CTX, true, 15);
    }

    static Cell single(RunUnit u, ResEnv env) {
        List<Cell> cells = runRes(u, env);
        assertThat(cells).hasSize(1);
        return cells.get(0);
    }

    @Test
    @DisplayName("REQ-120: 정상 자원 시도의 순서는 설계 5.3 과 같다(상태→제한→무부하→inject→사망→verify→사망→프로브→사망·관측→recover→verifyClean→원복→최종 사망→대기 30초)")
    void resourceAttemptOrder() {
        ResEnv env = new ResEnv();
        Cell c = single(resUnit(Map.of(), ScenarioId.R1), env);
        assertThat(c.verdict()).isEqualTo(Verdict.PASS);
        assertThat(env.events).containsExactly("probe", "state", "applyLimit:CPU_1CORE", "probe", "inject", "state",
                "verifyActive", "state", "probe", "state", "observe", "recover", "verifyClean",
                "restoreLimit:CPU_1CORE", "state", "await:30");

        ResEnv mem = new ResEnv();
        mem.loads.add(Optional.of(new Load(1.0, 491)));
        assertThat(single(resUnit(Map.of(), ScenarioId.R2), mem).verdict()).isEqualTo(Verdict.PASS);
        assertThat(mem.events).containsExactly("probe", "state", "applyLimit:MEM_1024", "probe", "observe", "inject",
                "state", "verifyActive", "state", "probe", "state", "observe", "recover", "verifyClean",
                "restoreLimit:MEM_1024", "state", "await:30");
    }

    @Test
    @DisplayName("REQ-120: inject 예외(생존)여도 원복 확인과 제한 원복이 실행되고 시도는 INVALID(주입 실패)")
    void resourceFinallyOnInjectException() {
        ResEnv env = new ResEnv();
        env.throwOn = "inject";
        Cell c = single(resUnit(Map.of(), ScenarioId.R1), env);
        assertThat(c.verdict()).isEqualTo(Verdict.INVALID);
        assertThat(c.evidence()).contains("주입 실패").contains("inject boom");
        // 핸들이 없으므로 recover 는 주입기(CommandInjector)의 best-effort 원복이 맡는다
        assertThat(env.events).doesNotContain("verifyActive", "recover")
                .containsSubsequence("inject", "verifyClean", "restoreLimit:CPU_1CORE");
    }

    @Test
    @DisplayName("REQ-120: 판정 프로브 예외여도 recover·verifyClean·제한 원복이 실행된다")
    void resourceFinallyOnProbeException() {
        ResEnv env = new ResEnv();
        env.throwOnProbe = 3;
        Cell c = single(resUnit(Map.of(), ScenarioId.R1), env);
        assertThat(c.verdict()).isEqualTo(Verdict.INVALID);
        assertThat(c.evidence()).contains("probe boom");
        assertThat(env.events).containsSubsequence("verifyActive", "recover", "verifyClean", "restoreLimit:CPU_1CORE");
    }

    @Test
    @DisplayName("REQ-120: 인터럽트되면 표식을 잠시 지우고 recover·제한 원복을 실행한 뒤 표식을 다시 세운다")
    void resourceFinallyOnInterrupt() {
        ResEnv env = new ResEnv();
        env.injector.interruptOnVerify = true;
        try {
            Cell c = runRes(resUnit(Map.of(), ScenarioId.R1, ScenarioId.R2), env).get(0);
            assertThat(c.verdict()).isEqualTo(Verdict.INVALID);
            assertThat(env.events).containsSubsequence("verifyActive", "recover", "restoreLimit:CPU_1CORE");
            assertThat(env.interruptedDuring).as("recover·restoreLimit 시점의 인터럽트 표식").containsOnly(false)
                    .hasSize(2);
            assertThat(Thread.currentThread().isInterrupted()).as("원복 뒤 다시 세운다").isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    @DisplayName("REQ-120: 시도 2에서 제한 원복이 실패하면 REQ-079 경로 — attempts 2, 스택 폐기, 남은 시나리오 INVALID(선행 원복 실패)")
    void restoreLimitFailureFollowsReq079() {
        ResEnv env = new ResEnv();
        env.restoreResults.add(true);
        env.restoreResults.add(false);
        List<Cell> cells = runRes(resUnit(Map.of(ScenarioId.R1, 3), ScenarioId.R1, ScenarioId.R2), env);
        assertThat(cells.get(0).attempts()).hasSize(2);
        assertThat(cells.get(1).verdict()).isEqualTo(Verdict.INVALID);
        assertThat(cells.get(1).evidence()).isEqualTo("INVALID(선행 원복 실패)");
        assertThat(env.discarded).isTrue();
    }

    /** R2 의 verifyActive(또는 inject)에서 예외를 내고, 그 뒤 serviceState(docker inspect)도 예외를 내는 env. */
    static ResEnv inspectFailsInR2(String failOn) {
        return new ResEnv() {
            int seen;
            boolean broken;

            @Override
            void event(String e) {
                if (e.equals(failOn) && ++seen == 2) {
                    events.add(e);
                    broken = true;
                    throw new IllegalStateException(e + " boom");
                }
                super.event(e);
            }

            @Override
            public ServiceState serviceState() {
                if (broken) {
                    events.add("state!");
                    throw new IllegalStateException("inspect boom");
                }
                return super.serviceState();
            }
        };
    }

    @Test
    @DisplayName("REQ-079: catch 안의 사망 검사가 실패해도 원래 예외를 잃지 않고 저널 행을 남기며 REQ-079 경로(스택 폐기)로 간다 — 앞서 측정한 R1 은 유지")
    void deathCheckFailureInCatchKeepsMeasuredCells() {
        for (String failOn : List.of("verifyActive", "inject")) {
            List<Journal.JournalEntry> rows = new java.util.ArrayList<>();
            RunContext ctx = RunContext.of("20261201-000000-0001", "sha", rows::add);
            ResEnv env = inspectFailsInR2(failOn);
            List<Cell> cells = ScenarioRunner.run(resUnit(Map.of(), ScenarioId.R1, ScenarioId.R2), env, ctx, true, 15);
            assertThat(cells).as(failOn).extracting(Cell::verdict).containsExactly(Verdict.PASS, Verdict.INVALID);
            assertThat(cells.get(1).evidence()).as(failOn).contains(failOn + " boom");
            assertThat(rows).as(failOn).hasSize(2);
            assertThat(rows.get(1).scenarioId()).isEqualTo("R2");
            assertThat(rows.get(1).error()).as(failOn).contains(failOn + " boom").contains("사망 검사 오류: inspect boom");
            assertThat(env.discarded).as(failOn + ": 상태를 알 수 없으니 스택을 버린다").isTrue();
            assertThat(env.events).as(failOn).contains("restoreLimit:MEM_1024");
        }
    }

    @Test
    @DisplayName("REQ-121: inject 직후 사망이면 verifyActive 없이 RED(컨테이너 사망(inject))이고 재기동 뒤 120초 대기한다")
    void deathAfterInjectIsRed() {
        ResEnv env = new ResEnv();
        env.killOn = "inject";
        Cell c = single(resUnit(Map.of(), ScenarioId.R2), env);
        assertThat(c.verdict()).isEqualTo(Verdict.RED);
        assertThat(c.minMet()).isFalse();
        assertThat(c.evidence()).isEqualTo("컨테이너 사망(inject)");
        assertThat(env.events).doesNotContain("verifyActive").contains("await:120");
    }

    @Test
    @DisplayName("REQ-121: 프로브 뒤(최종 검사)에만 사망이 보여도 응답 판정(PASS)보다 우선해 RED")
    void deathBeforeVerdictOverridesPass() {
        ResEnv env = new ResEnv();
        env.killOn = "observe";
        Cell c = single(resUnit(Map.of(), ScenarioId.R1), env);
        assertThat(c.verdict()).isEqualTo(Verdict.RED);
        assertThat(c.evidence()).isEqualTo("컨테이너 사망(final)");
    }

    @Test
    @DisplayName("REQ-122: 최종 검사에서만 사망이 보이면 재기동(제한 원복) 뒤 verifyClean 을 다시 실행해 그 값을 기록한다")
    void finalDeathRechecksCleanAfterRestart() {
        List<Journal.JournalEntry> rows = new java.util.ArrayList<>();
        RunContext ctx = RunContext.of("20261201-000000-0000", "sha", rows::add);
        ResEnv env = new ResEnv();
        env.killOn = "observe";
        // 죽은 컨테이너에서 읽은 첫 값(ACTIVE)이 아니라 재기동 뒤 값(INACTIVE)이 기록돼야 한다
        env.injector.cleans.add(Verification.ACTIVE);
        env.injector.cleans.add(Verification.INACTIVE);
        List<Cell> cells = ScenarioRunner.run(resUnit(Map.of(), ScenarioId.R1), env, ctx, true, 15);
        assertThat(cells).singleElement().satisfies(c -> {
            assertThat(c.verdict()).isEqualTo(Verdict.RED);
            assertThat(c.evidence()).isEqualTo("컨테이너 사망(final)");
        });
        assertThat(env.events.lastIndexOf("verifyClean")).as("재기동(제한 원복) 뒤 verifyClean")
                .isGreaterThan(env.events.indexOf("restoreLimit:CPU_1CORE"));
        assertThat(rows).singleElement().satisfies(r -> {
            assertThat(r.died()).isTrue();
            assertThat(r.verifyClean()).isEqualTo(Verification.INACTIVE);
        });
        assertThat(env.discarded).as("재기동 뒤 깨끗하면 스택을 버리지 않는다").isFalse();
    }

    @Test
    @DisplayName("REQ-121: Running 이 true 여도 StartedAt 또는 RestartCount 가 바뀌면 사망이다")
    void startedAtChangeIsDeath() {
        ResEnv env = new ResEnv();
        env.killOn = "verifyActive";
        env.stateOn = new ServiceState("t9", 0, true, false);
        Cell c = single(resUnit(Map.of(), ScenarioId.R1), env);
        assertThat(c.verdict()).isEqualTo(Verdict.RED);
        assertThat(c.evidence()).isEqualTo("컨테이너 사망(verify)");

        ResEnv restarted = new ResEnv();
        restarted.killOn = "verifyActive";
        restarted.stateOn = new ServiceState("t0", 1, true, false);
        assertThat(single(resUnit(Map.of(), ScenarioId.R1), restarted).verdict()).isEqualTo(Verdict.RED);
    }

    @Test
    @DisplayName("REQ-121: OOMKilled 표식만 바뀌고 PID 1 이 살아 있으면 사망이 아니다")
    void oomFlagAloneIsNotDeath() {
        ResEnv env = new ResEnv();
        env.killOn = "verifyActive";
        env.stateOn = new ServiceState("t0", 0, true, true);
        env.loads.add(Optional.of(new Load(1.0, 491)));
        assertThat(single(resUnit(Map.of(), ScenarioId.R2), env).verdict()).isEqualTo(Verdict.PASS);
    }

    @Test
    @DisplayName("REQ-121: inject 가 예외로 끝나도 사망이면 RED")
    void injectExceptionWithDeathIsRed() {
        ResEnv env = new ResEnv();
        env.killOn = "inject";
        env.throwOn = "inject";
        Cell c = single(resUnit(Map.of(), ScenarioId.R2), env);
        assertThat(c.verdict()).isEqualTo(Verdict.RED);
        assertThat(c.evidence()).isEqualTo("컨테이너 사망(inject)");
    }

    @Test
    @DisplayName("REQ-121: inject 가 예외로 끝나고 컨테이너가 살아 있으면 INVALID(주입 실패)")
    void injectExceptionAliveIsInvalid() {
        ResEnv env = new ResEnv();
        env.throwOn = "inject";
        Cell c = single(resUnit(Map.of(), ScenarioId.R2), env);
        assertThat(c.verdict()).isEqualTo(Verdict.INVALID);
        assertThat(c.evidence()).startsWith("INVALID(주입 실패");
    }

    @Test
    @DisplayName("REQ-122: 사망 시도의 저널 행은 died=true, verifyActive UNVERIFIED(미실행), verifyClean 은 재기동 뒤 실제 값")
    void deathJournalRow() {
        List<Journal.JournalEntry> rows = new java.util.ArrayList<>();
        RunContext ctx = RunContext.of("20261201-000000-0000", "sha", rows::add);
        ResEnv env = new ResEnv();
        env.killOn = "inject";
        ScenarioRunner.run(resUnit(Map.of(), ScenarioId.R2), env, ctx, true, 15);
        assertThat(rows).singleElement().satisfies(r -> {
            assertThat(r.died()).isTrue();
            assertThat(r.verifyActive()).isEqualTo(Verification.UNVERIFIED);
            assertThat(r.verifyClean()).isEqualTo(Verification.INACTIVE);
            assertThat(r.domain()).isEqualTo("SERVICE");
            assertThat(r.wiring()).isEqualTo("n/a");
            assertThat(r.kind()).isEqualTo(FaultKind.MEM_PRESSURE);
        });
        assertThat(env.events.indexOf("verifyClean")).as("재기동(제한 원복) 뒤 verifyClean")
                .isGreaterThan(env.events.indexOf("restoreLimit:MEM_1024"));

        rows.clear();
        ScenarioRunner.run(resUnit(Map.of(), ScenarioId.R1), new ResEnv(), ctx, true, 15);
        assertThat(rows).singleElement().satisfies(r -> {
            assertThat(r.died()).isNull();
            assertThat(r.verifyActive()).isEqualTo(Verification.ACTIVE);
        });
    }

    @Test
    @DisplayName("REQ-123: 생존 & 프로브 직후 관측이 임계 미만(CPU < 80%, 메모리 < activeMb)이거나 관측 없음이면 INVALID(부하 소실)")
    void loadLossIsInvalid() {
        ResEnv cpu = new ResEnv();
        cpu.load = Optional.of(new Load(10.0, 500));
        Cell c = single(resUnit(Map.of(), ScenarioId.R1), cpu);
        assertThat(c.verdict()).isEqualTo(Verdict.INVALID);
        assertThat(c.evidence()).contains("부하 소실");

        ResEnv mem = new ResEnv();
        mem.loads.add(Optional.of(new Load(1.0, 491)));
        mem.loads.add(Optional.of(new Load(1.0, 682))); // activeMb 683 미만
        assertThat(single(resUnit(Map.of(), ScenarioId.R2), mem).evidence()).contains("부하 소실");

        ResEnv none = new ResEnv();
        none.load = Optional.empty();
        assertThat(single(resUnit(Map.of(), ScenarioId.R1), none).evidence()).contains("부하 소실");
    }

    @Test
    @DisplayName("REQ-124: 프로브를 실행한 시도의 증거에 관측 부하(부하 CPU n% / 메모리 m/1024MB)가 붙고, 사망 시도는 컨테이너 사망(<단계>)")
    void resourceEvidenceCarriesLoad() {
        Cell r1 = single(resUnit(Map.of(), ScenarioId.R1), new ResEnv());
        assertThat(r1.evidence()).startsWith("status=200 (100ms").endsWith(", 부하 CPU 98%");

        ResEnv mem = new ResEnv();
        mem.loads.add(Optional.of(new Load(1.0, 491)));
        mem.loads.add(Optional.of(new Load(1.0, 701)));
        assertThat(single(resUnit(Map.of(), ScenarioId.R2), mem).evidence()).startsWith("status=200")
                .endsWith(", 메모리 701/1024MB");

        ResEnv dead = new ResEnv();
        dead.killOnProbe = 3;
        Cell d = single(resUnit(Map.of(), ScenarioId.R1), dead);
        assertThat(d.evidence()).isEqualTo("컨테이너 사망(probe)");
        assertThat(d.attempts().get(0).status()).isEqualTo("200");
    }

    @Test
    @DisplayName("REQ-118: R1 은 시도마다 cpuSaturate(4) 를 주입하고 응답 & 1,000ms 미만이면 이상")
    void r1JudgedWithFourWorkers() {
        ResEnv fast = new ResEnv();
        Cell c = single(resUnit(Map.of(), ScenarioId.R1), fast);
        assertThat(fast.injector.specs).containsExactly(FaultSpec.cpuSaturate(4));
        assertThat(c.minMet()).isTrue();
        assertThat(c.idealMet()).isTrue();

        ResEnv slow = new ResEnv();
        slow.probeMs = 1500;
        Cell s = single(resUnit(Map.of(), ScenarioId.R1), slow);
        assertThat(s.verdict()).isEqualTo(Verdict.PASS);
        assertThat(s.idealMet()).isFalse();
    }

    @Test
    @DisplayName("REQ-119: R2 는 U0 로 점유량을 계산해 memPressure(bytes, 85, activeMb, cleanMb) 를 주입하고, U0 769 면 INVALID(제한 하 여유 부족) + 제한 원복")
    void r2InsufficientHeadroomInvalid() {
        ResEnv ok = new ResEnv();
        ok.loads.add(Optional.of(new Load(1.0, 491)));
        single(resUnit(Map.of(), ScenarioId.R2), ok);
        assertThat(ok.injector.specs).containsExactly(FaultSpec.memPressure(335544320L, 85, 683, 587));

        ResEnv tight = new ResEnv();
        tight.loads.add(Optional.of(new Load(1.0, 769)));
        Cell c = single(resUnit(Map.of(), ScenarioId.R2), tight);
        assertThat(c.verdict()).isEqualTo(Verdict.INVALID);
        assertThat(c.evidence()).contains("제한 하 여유 부족");
        assertThat(tight.injector.specs).isEmpty();
        assertThat(tight.events).contains("restoreLimit:MEM_1024");
    }

    @Test
    @DisplayName("REQ-119: 무부하 사용량(U0) 관측이 3회 연속 비면 INVALID(관측 불가)이고 주입하지 않는다")
    void u0UnobservableIsInvalid() {
        ResEnv env = new ResEnv();
        env.load = Optional.empty();
        Cell c = single(resUnit(Map.of(), ScenarioId.R2), env);
        assertThat(c.verdict()).isEqualTo(Verdict.INVALID);
        assertThat(c.evidence()).contains("관측 불가");
        assertThat(env.events.stream().filter("observe"::equals).count()).isEqualTo(3);
        assertThat(env.injector.specs).isEmpty();
        assertThat(env.events).contains("restoreLimit:MEM_1024");
    }

    @Test
    @DisplayName("REQ-107: SERVICE 단위는 주입기에 Dependency.SERVICE 대상 FaultSpec 을 넘기고 supported(SERVICE) 로 N/S 를 판단한다")
    void serviceUnitUsesServiceTarget() {
        ResEnv env = new ResEnv();
        single(resUnit(Map.of(), ScenarioId.R1), env);
        assertThat(env.injector.specs).allMatch(s -> s.dependency() == Dependency.SERVICE);
        ResEnv ns = new ResEnv() {
            final ResInjector none = new ResInjector(this) {
                @Override
                public Set<FaultKind> supported(Dependency dep) {
                    return dep == Dependency.SERVICE ? EnumSet.of(FaultKind.MEM_PRESSURE) : EnumSet.allOf(FaultKind.class);
                }
            };

            @Override
            public FaultInjector injector() {
                return none;
            }
        };
        Cell c = single(resUnit(Map.of(), ScenarioId.R1), ns);
        assertThat(c.verdict()).isEqualTo(Verdict.NS);
        assertThat(ns.events).doesNotContain("applyLimit:CPU_1CORE");
    }
}
