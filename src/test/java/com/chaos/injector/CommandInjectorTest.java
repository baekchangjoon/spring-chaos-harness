package com.chaos.injector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chaos.config.CommandInjectorConfig;
import com.chaos.config.HookConfig;
import com.chaos.config.SelfTestMode;
import com.chaos.config.ServiceContribution;
import com.chaos.config.Wiring;
import com.chaos.report.Journal;
import com.chaos.report.RunContext;
import com.chaos.config.FaultCommandConfig;
import com.chaos.support.Dependency;
import com.chaos.support.Unit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Unit
class CommandInjectorTest {

    @TempDir
    Path tmp;

    private CommandInjector injector(FaultCommandConfig blackhole) {
        Map<FaultKind, Optional<FaultCommandConfig>> faults = new EnumMap<>(FaultKind.class);
        for (FaultKind k : FaultKind.values()) {
            faults.put(k, Optional.empty());
        }
        faults.put(FaultKind.DOWN_BLACKHOLE, Optional.of(blackhole));
        return new CommandInjector("cmd", new CommandInjectorConfig(faults), tmp.resolve("out"));
    }

    private static FaultCommandConfig cmd(List<String> inject, List<String> recover, int timeout) {
        return new FaultCommandConfig(inject, recover, null, null, timeout);
    }

    @Test
    @DisplayName("REQ-031: 타임아웃이면 자손 프로세스까지 강제 종료하고 CommandTimeoutException")
    void timeoutKillsDescendants() throws Exception {
        Path child = tmp.resolve("child");
        CommandInjector inj = injector(cmd(
                List.of("sh", "-c", "sleep 120 & echo $! > " + child + "; wait"), List.of("true"), 2));
        FaultSpec spec = FaultSpec.blackhole(Dependency.DB);
        long t0 = System.nanoTime();
        assertThatThrownBy(() -> inj.inject(spec)).isInstanceOf(CommandTimeoutException.class);
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(3_000);
        long pid = Long.parseLong(Files.readString(child).trim());
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(2))
                .until(() -> !ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
    }

    @Test
    @DisplayName("REQ-031: argv 는 쉘 해석 없이 실행된다")
    void noShellInterpretation() {
        Path x = tmp.resolve("x");
        CommandInjector inj = injector(cmd(List.of("echo", "a;touch " + x), List.of("true"), 5));
        inj.inject(FaultSpec.blackhole(Dependency.DB)).close();
        assertThat(x).doesNotExist();
    }

    @Test
    @DisplayName("REQ-031: recover 가 실패하면 1회 재시도 후 RestoreFailedException")
    void recoverRetriedOnce() throws Exception {
        Path count = tmp.resolve("count");
        CommandInjector inj = injector(cmd(List.of("true"),
                List.of("sh", "-c", "echo x >> " + count + "; exit 1"), 5));
        FaultHandle h = inj.inject(FaultSpec.blackhole(Dependency.DB));
        assertThatThrownBy(h::close).isInstanceOf(RestoreFailedException.class);
        assertThat(Files.readAllLines(count)).hasSize(2);
    }

    @Test
    @DisplayName("REQ-031: 큰 출력도 교착 없이 끝나고 저널용으로 앞 2KB 만 남는다")
    void largeOutputNoDeadlock() {
        CommandInjector inj = injector(cmd(
                List.of("sh", "-c", "head -c 1048576 /dev/zero | tr '\\0' a"), List.of("true"), 10));
        long t0 = System.nanoTime();
        inj.inject(FaultSpec.blackhole(Dependency.DB)).close();
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(10_000);
        assertThat(inj.lastOutputHead()).hasSizeLessThanOrEqualTo(2048).startsWith("aaaa");
    }

    @Test
    @DisplayName("REQ-031: inject 실패의 진단(저널 error 로 남는 예외 메시지)에는 출력 앞 2KB 만 담긴다")
    void injectFailureMessageCarriesOutputHeadOnly() {
        CommandInjector inj = injector(cmd(
                List.of("sh", "-c", "head -c 1048576 /dev/zero | tr '\\0' a; exit 4"), List.of("true"), 10));
        FaultSpec blackhole = FaultSpec.blackhole(Dependency.DB);
        assertThatThrownBy(() -> inj.inject(blackhole))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exit 4").hasMessageContaining("aaaa")
                .satisfies(e -> assertThat(e.getMessage()).hasSizeLessThanOrEqualTo(2048 + 100));
    }

    @Test
    @DisplayName("inject 가 non-zero 로 끝나면 recover 를 best-effort 로 1회 실행하고 예외를 낸다")
    void injectFailureRunsRecover() {
        Path marker = tmp.resolve("marker");
        CommandInjector inj = injector(cmd(List.of("sh", "-c", "exit 3"), List.of("touch", marker.toString()), 5));
        FaultSpec spec = FaultSpec.blackhole(Dependency.DB);
        assertThatThrownBy(() -> inj.inject(spec))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("exit 3");
        assertThat(marker).exists();
    }

    @Test
    @DisplayName("REQ-025: verify 가 없으면 verifyActive·verifyClean 은 UNVERIFIED")
    void unverifiedWithoutVerify() {
        CommandInjector inj = injector(cmd(List.of("true"), List.of("true"), 5));
        FaultHandle h = inj.inject(FaultSpec.blackhole(Dependency.DB));
        assertThat(h.verifyActive()).isEqualTo(Verification.UNVERIFIED);
        h.close();
        assertThat(inj.verifyClean(Dependency.DB)).isEqualTo(Verification.UNVERIFIED);
    }

    @Test
    @DisplayName("REQ-025: verify stdout(trim)이 verifyExpect 와 같으면 ACTIVE, 원복 후 다르면 INACTIVE")
    void verifyComparesTrimmedStdout() throws Exception {
        Path state = tmp.resolve("state");
        Files.writeString(state, "false");
        CommandInjector inj = injector(new FaultCommandConfig(
                List.of("sh", "-c", "printf true > " + state), List.of("sh", "-c", "printf false > " + state),
                List.of("cat", state.toString()), "true", 5));
        FaultHandle h = inj.inject(FaultSpec.blackhole(Dependency.DB));
        assertThat(h.verifyActive()).isEqualTo(Verification.ACTIVE);
        h.close();
        assertThat(inj.verifyClean(Dependency.DB)).isEqualTo(Verification.INACTIVE);
    }

    @Test
    @DisplayName("REQ-026: 미지원 종류는 UnsupportedFaultException 이고 supported(DB) 는 {DOWN_BLACKHOLE}")
    void unsupportedThrows() {
        CommandInjector inj = injector(cmd(List.of("true"), List.of("true"), 5));
        assertThat(inj.supported(Dependency.DB)).containsExactly(FaultKind.DOWN_BLACKHOLE);
        FaultSpec latency = FaultSpec.latency(Dependency.DB, 100);
        assertThatThrownBy(() -> inj.inject(latency))
                .isInstanceOf(UnsupportedFaultException.class);
    }

    @Test
    @DisplayName("REQ-031: inject 가 타임아웃이면 recover 를 best-effort 로 실행하고 verifyClean 이 그 장애를 기준으로 확인한다")
    void injectTimeoutRunsRecoverAndTracksFault() throws Exception {
        Path marker = tmp.resolve("recovered");
        Path state = tmp.resolve("state");
        Files.writeString(state, "true");
        CommandInjector inj = injector(new FaultCommandConfig(
                List.of("sh", "-c", "sleep 30"), List.of("sh", "-c", "touch " + marker + "; printf false > " + state),
                List.of("cat", state.toString()), "true", 1));
        FaultSpec spec = FaultSpec.blackhole(Dependency.DB);
        assertThatThrownBy(() -> inj.inject(spec)).isInstanceOf(CommandTimeoutException.class);
        assertThat(marker).exists();
        assertThat(inj.verifyClean(Dependency.DB)).isEqualTo(Verification.INACTIVE);
        Files.writeString(state, "true");
        assertThat(inj.verifyClean(Dependency.DB)).as("타임아웃된 장애도 추적한다").isEqualTo(Verification.ACTIVE);
    }

    // ------------------------------------------------------------ 2단계(REQ-065, 070~072)

    final List<Journal.JournalEntry> rows = new CopyOnWriteArrayList<>();

    /** 테스트용 스택 컨텍스트: 의존성 목록과 변수만 제공한다. */
    static StackContext ctx(Set<Dependency> deps) {
        return new StackContext() {
            public String containerId(String role) {
                return "id-" + role;
            }

            public java.util.Optional<eu.rekawek.toxiproxy.Proxy> proxy(Dependency dep) {
                return java.util.Optional.empty();
            }

            public Wiring wiring(Dependency dep) {
                return Wiring.DIRECT;
            }

            public org.testcontainers.containers.Network network() {
                return null;
            }

            public String runId() {
                return "run1";
            }

            public Map<String, String> vars(Dependency dep) {
                return Map.of("dep.container", "c-" + dep, "dep.port", "1", "run.id", "run1", "stack.id", "stk");
            }

            public Set<Dependency> dependencies() {
                return deps;
            }

            public String stackId() {
                return "stk";
            }

            public String targetName() {
                return "petclinic";
            }
        };
    }

    private Path script(Path dir, String name, String body) throws Exception {
        Path f = dir.resolve(name);
        Files.createDirectories(f.getParent());
        Files.writeString(f, "#!/bin/sh\n" + body + "\n");
        f.toFile().setExecutable(true);
        return f;
    }

    private CommandInjector hooked(Path root, HookConfig prepare, HookConfig cleanup, int hookTimeout,
                                   ServiceContribution svc) {
        Map<FaultKind, Optional<FaultCommandConfig>> faults = new EnumMap<>(FaultKind.class);
        for (FaultKind k : FaultKind.values()) {
            faults.put(k, Optional.empty());
        }
        faults.put(FaultKind.LATENCY, Optional.of(new FaultCommandConfig(List.of("scripts/injectors/x.sh", "inject"),
                List.of("true"), List.of("scripts/injectors/x.sh", "status"), "active", 5, "clean")));
        CommandInjectorConfig c = new CommandInjectorConfig(Map.copyOf(faults), InjectionPoint.IN_PROCESS, "메서드",
                VerifyMode.SELF_REPORTED, SelfTestMode.SERVICE, null, hookTimeout, svc, prepare, cleanup);
        return new CommandInjector("svc", c, tmp.resolve("out"), root,
                RunContext.of("run1", "sha1", rows::add));
    }

    @Test
    @DisplayName("REQ-065: injectionPoint·unit·verifyMode 는 설정값을 돌려준다")
    void injectionPointAndVerifyModeFromConfig() {
        CommandInjector inj = hooked(tmp, null, null, 5, null);
        assertThat(inj.injectionPoint()).isEqualTo(InjectionPoint.IN_PROCESS);
        assertThat(inj.unit()).isEqualTo("메서드");
        assertThat(inj.verifyMode()).isEqualTo(VerifyMode.SELF_REPORTED);
    }

    @Test
    @DisplayName("REQ-070: argv[0] 상대경로 스크립트는 하니스 루트 기준으로 실행된다(공백 포함 경로)")
    void relativeScriptResolvedAgainstRootWithSpaces() throws Exception {
        Path root = tmp.resolve("root dir");
        Path marker = tmp.resolve("ran");
        script(root, "scripts/injectors/x.sh", "[ \"$1\" = inject ] && touch '" + marker + "'; [ \"$1\" = status ] && echo active; exit 0");
        CommandInjector inj = hooked(root, null, null, 5, null);
        inj.onStackStarted(ctx(Set.of(Dependency.DB)));
        FaultHandle h = inj.inject(FaultSpec.latency(Dependency.DB, 10));
        assertThat(marker).exists();
        assertThat(h.verifyActive()).isEqualTo(Verification.ACTIVE);
    }

    @Test
    @DisplayName("REQ-071: prepare 는 scope 대로 실행되고 source=prepare 저널 행을 남긴다")
    void prepareScopes() throws Exception {
        Path log = tmp.resolve("prep.log");
        script(tmp, "p.sh", "echo \"$1\" >> '" + log + "'");
        CommandInjector stack = hooked(tmp, new HookConfig(HookConfig.Scope.STACK, List.of(tmp + "/p.sh", "${chaos.stack.id}")),
                null, 5, null);
        stack.onStackStarted(ctx(Set.of(Dependency.DB, Dependency.REDIS)));
        assertThat(Files.readAllLines(log)).containsExactly("stk");
        Files.delete(log);
        rows.clear();
        CommandInjector dep = hooked(tmp, new HookConfig(HookConfig.Scope.DEPENDENCY, List.of(tmp + "/p.sh", "${chaos.dep.container}")),
                null, 5, null);
        dep.onStackStarted(ctx(new java.util.TreeSet<>(Set.of(Dependency.DB, Dependency.REDIS))));
        assertThat(Files.readAllLines(log)).containsExactlyInAnyOrder("c-DB", "c-REDIS");
        assertThat(rows).hasSize(2).allSatisfy(r -> {
            assertThat(r.source()).isEqualTo("prepare");
            assertThat(r.kind()).isNull();
            assertThat(r.scenarioId()).isNull();
            assertThat(r.stackId()).isEqualTo("stk");
            assertThat(r.target()).isEqualTo("petclinic");
            assertThat(r.injectMs()).isGreaterThanOrEqualTo(0);
        });
        assertThat(rows).extracting(Journal.JournalEntry::domain).containsExactlyInAnyOrder("DB", "REDIS");
        assertThat(dep.prepareFailure()).isEmpty();
    }

    @Test
    @DisplayName("REQ-071: prepare 실패는 예외 없이 prepareFailure 로 보관된다")
    void prepareFailureRecordedNotThrown() throws Exception {
        script(tmp, "bad.sh", "echo boom >&2; exit 3");
        CommandInjector inj = hooked(tmp, new HookConfig(HookConfig.Scope.STACK, List.of(tmp + "/bad.sh")), null, 5, null);
        inj.onStackStarted(ctx(Set.of(Dependency.DB)));
        assertThat(inj.prepareFailure()).hasValueSatisfying(m -> assertThat(m).contains("exit 3"));
        assertThat(rows).singleElement().satisfies(r -> assertThat(r.error()).contains("exit 3"));
    }

    @Test
    @DisplayName("REQ-071: prepare 가 hookTimeoutSeconds 를 넘기면 준비 실패이고 자손 프로세스도 종료된다")
    void prepareTimeoutKillsDescendants() throws Exception {
        Path child = tmp.resolve("child");
        script(tmp, "slow.sh", "sleep 60 & echo $! > '" + child + "'; wait");
        CommandInjector inj = hooked(tmp, new HookConfig(HookConfig.Scope.STACK, List.of(tmp + "/slow.sh")), null, 2, null);
        inj.onStackStarted(ctx(Set.of(Dependency.DB)));
        assertThat(inj.prepareFailure()).isPresent();
        long pid = Long.parseLong(Files.readString(child).trim());
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(5))
                .until(() -> !ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
    }

    @Test
    @DisplayName("REQ-072: cleanup 은 의존성마다 실행되고 실패하면 1회 재시도 후 예외 없이 끝난다")
    void cleanupPerDependencyRetriesNeverThrows() throws Exception {
        Path log = tmp.resolve("clean.log");
        script(tmp, "c.sh", "echo \"$1\" >> '" + log + "'; exit 1");
        CommandInjector inj = hooked(tmp, null, new HookConfig(HookConfig.Scope.DEPENDENCY,
                List.of(tmp + "/c.sh", "${chaos.dep.container}")), 5, null);
        inj.onStackStarted(ctx(new java.util.TreeSet<>(Set.of(Dependency.DB, Dependency.REDIS))));
        inj.close();
        assertThat(Files.readAllLines(log)).hasSize(4);
        assertThat(rows).hasSize(2).allSatisfy(r -> {
            assertThat(r.source()).isEqualTo("cleanup");
            assertThat(r.error()).contains("exit 1");
        });
    }

    @Test
    @DisplayName("REQ-072: 스택이 기동되지 않았으면 cleanup 을 실행하지 않고 예외도 없다")
    void cleanupWithoutStackStartedDoesNotThrow() throws Exception {
        Path log = tmp.resolve("clean.log");
        script(tmp, "c.sh", "echo x >> '" + log + "'");
        CommandInjector inj = hooked(tmp, null, new HookConfig(HookConfig.Scope.STACK, List.of(tmp + "/c.sh")), 5, null);
        inj.close();
        assertThat(log).doesNotExist();
    }

    @Test
    @DisplayName("REQ-086: verifyCleanExpect 가 있으면 그 값과 같을 때만 깨끗하다(mismatch 는 깨끗하지 않다)")
    void mismatchIsNotClean() throws Exception {
        Path state = tmp.resolve("state");
        Files.writeString(state, "active");
        script(tmp, "scripts/injectors/x.sh", "[ \"$1\" = status ] && cat '" + state + "'; exit 0");
        CommandInjector inj = hooked(tmp, null, null, 5, null);
        inj.onStackStarted(ctx(Set.of(Dependency.DB)));
        inj.inject(FaultSpec.latency(Dependency.DB, 10));
        Files.writeString(state, "mismatch");
        assertThat(inj.verifyClean(Dependency.DB)).isEqualTo(Verification.ACTIVE);
        Files.writeString(state, "clean");
        assertThat(inj.verifyClean(Dependency.DB)).isEqualTo(Verification.INACTIVE);
    }

    @Test
    @DisplayName("REQ-068: customize 는 변형 이미지와 env(치환 전 원문)를 스택에 기여한다")
    void customizeContributesVariantAndEnv() {
        CommandInjector inj = hooked(tmp, null, null, 5,
                new ServiceContribution("cm4sb", Map.of("P", "${chaos.target.profile},x")));
        Map<String, String> env = new HashMap<>();
        List<String> variant = new ArrayList<>();
        inj.customize(new StackSpec() {
            public void addContainer(org.testcontainers.containers.GenericContainer<?> c, String alias) {
            }

            public void serviceEnv(String k, String v) {
                env.put(k, v);
            }

            public void serviceCapAdd(String c) {
            }

            public void serviceBind(String h, String c) {
            }

            public Wiring wiring(Dependency dep) {
                return Wiring.DIRECT;
            }

            public void serviceImageVariant(String name) {
                variant.add(name);
            }
        });
        assertThat(variant).containsExactly("cm4sb");
        assertThat(env).containsEntry("P", "${chaos.target.profile},x");
    }

    @Test
    @DisplayName("리뷰 I4: 실행 중 인터럽트되면 명령과 자손 프로세스를 죽인다")
    void interruptKillsDescendants() throws Exception {
        Path child = tmp.resolve("ichild");
        CommandInjector inj = injector(cmd(
                List.of("sh", "-c", "sleep 120 & echo $! > " + child + "; wait"), List.of("true"), 60));
        Thread t = new Thread(() -> {
            try {
                inj.inject(FaultSpec.blackhole(Dependency.DB));
            } catch (RuntimeException ignored) {
                // 인터럽트로 끝난다
            }
        });
        t.start();
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(5)).until(() -> Files.exists(child)
                && !Files.readString(child).isBlank());
        long pid = Long.parseLong(Files.readString(child).trim());
        t.interrupt();
        t.join(5_000);
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(5))
                .until(() -> !ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
    }

    private CommandInjector resource(FaultCommandConfig cpu) {
        Map<FaultKind, Optional<FaultCommandConfig>> faults = new EnumMap<>(FaultKind.class);
        for (FaultKind k : FaultKind.values()) {
            faults.put(k, Optional.empty());
        }
        faults.put(FaultKind.CPU_SATURATE, Optional.of(cpu));
        faults.put(FaultKind.DOWN_REFUSE, Optional.of(new FaultCommandConfig(List.of("true"), List.of("true"), null, null, 5)));
        CommandInjectorConfig c = new CommandInjectorConfig(Map.copyOf(faults), InjectionPoint.CONTAINER_RUNTIME, "프로세스",
                VerifyMode.INDEPENDENT, SelfTestMode.RESOURCE, null, 5, null, null, null);
        return new CommandInjector("res", c, tmp.resolve("out"), tmp, null);
    }

    @Test
    @DisplayName("REQ-107: 자원 종류는 SERVICE 대상에서만, 나머지 종류는 의존성 대상에서만 지원한다")
    void supportedPerTarget() {
        CommandInjector inj = resource(new FaultCommandConfig(List.of("true"), List.of("true"), null, null, 5));
        assertThat(inj.supported(Dependency.SERVICE)).containsExactly(FaultKind.CPU_SATURATE);
        assertThat(inj.supported(Dependency.DB)).containsExactly(FaultKind.DOWN_REFUSE);
    }

    @Test
    @DisplayName("REQ-110: 장애 argv 의 ${chaos.fault.workers} 는 FaultSpec params 로 치환된다")
    void resourceParamsSubstituted() throws Exception {
        Path out = tmp.resolve("argv");
        CommandInjector inj = resource(new FaultCommandConfig(
                List.of("sh", "-c", "echo \"$0\" > " + out, "${chaos.fault.workers}"), List.of("true"), null, null, 5));
        inj.onStackStarted(ctx(Set.of(Dependency.DB)));
        inj.inject(FaultSpec.cpuSaturate(4)).close();
        assertThat(Files.readString(out).strip()).isEqualTo("4");
    }

    @Test
    @DisplayName("REQ-126: verifyCleanCommand 가 있으면 그 argv 를 실행하고 stdout = verifyCleanExpect 일 때만 INACTIVE")
    void verifyCleanCommandUsed() throws Exception {
        Path state = tmp.resolve("clean-state");
        Files.writeString(state, "active");
        FaultCommandConfig cpu = new FaultCommandConfig(List.of("true"), List.of("true"),
                List.of("echo", "active"), "active", 5, "clean", List.of("cat", state.toString()));
        CommandInjector inj = resource(cpu);
        inj.onStackStarted(ctx(Set.of(Dependency.DB)));
        FaultHandle h = inj.inject(FaultSpec.cpuSaturate(4));
        assertThat(h.verifyActive()).isEqualTo(Verification.ACTIVE);
        h.close();
        assertThat(inj.verifyClean(Dependency.SERVICE)).as("verify(echo active) 가 아니라 verifyCleanCommand 를 쓴다")
                .isEqualTo(Verification.ACTIVE);
        Files.writeString(state, "clean");
        assertThat(inj.verifyClean(Dependency.SERVICE)).isEqualTo(Verification.INACTIVE);
        Files.writeString(state, "mismatch");
        assertThat(inj.verifyClean(Dependency.SERVICE)).isEqualTo(Verification.ACTIVE);
        FaultCommandConfig failing = new FaultCommandConfig(List.of("true"), List.of("true"), List.of("echo", "active"),
                "active", 5, "clean", List.of("sh", "-c", "echo clean; exit 3"));
        CommandInjector bad = resource(failing);
        bad.onStackStarted(ctx(Set.of(Dependency.DB)));
        bad.inject(FaultSpec.cpuSaturate(4)).close();
        assertThat(bad.verifyClean(Dependency.SERVICE)).as("non-zero 는 ACTIVE").isEqualTo(Verification.ACTIVE);
    }
}
