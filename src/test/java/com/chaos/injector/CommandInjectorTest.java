package com.chaos.injector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chaos.config.CommandInjectorConfig;
import com.chaos.config.FaultCommandConfig;
import com.chaos.support.Dependency;
import com.chaos.support.Unit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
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
}
