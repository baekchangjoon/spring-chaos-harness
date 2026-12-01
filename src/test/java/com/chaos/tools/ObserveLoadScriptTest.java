package com.chaos.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.Unit;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** observe-load.sh 의 판정 로직(Docker 없음): 가짜 docker 가 docker stats 샘플을 순서대로 낸다. */
@Unit
class ObserveLoadScriptTest {

    static final Path ROOT = Path.of(System.getProperty("user.dir")).toAbsolutePath();

    @TempDir
    Path tmp;

    record Out(int exit, String out, long ms) {
    }

    /**
     * 샘플 줄(CPUPerc|MemUsage)을 순서대로 내는 가짜 docker. 샘플이 떨어지면 마지막 줄을 반복한다. EMPTY 는 빈 출력.
     * running = inspect 결과("true"/"false"), null 이면 컨테이너 없음.
     */
    Map<String, String> fakeDocker(String running, String... samples) throws IOException {
        Path bin = Files.createDirectories(tmp.resolve("bin"));
        Files.write(tmp.resolve("seq"), List.of(samples));
        Path d = bin.resolve("docker");
        String inspect = running == null ? "echo \"Error: No such object: $4\" >&2; exit 1" : "echo " + running;
        Files.writeString(d, """
                #!/bin/sh
                T='%s'
                case "$1" in
                  inspect) %s ;;
                  stats)
                    n=$(cat "$T/n" 2>/dev/null || echo 0); n=$((n + 1)); echo "$n" > "$T/n"
                    line=$(sed -n "${n}p" "$T/seq"); [ -n "$line" ] || line=$(tail -1 "$T/seq"); [ "$line" = EMPTY ] && line=
                    echo "$line" ;;
                  *) exit 0 ;;
                esac
                """.formatted(tmp, inspect));
        d.toFile().setExecutable(true);
        Map<String, String> env = new HashMap<>();
        env.put("PATH", bin + ":" + System.getenv("PATH"));
        env.put("OBSERVE_DEADLINE_SEC", "3");
        env.put("OBSERVE_INTERVAL_SEC", "0");
        return env;
    }

    Out run(Map<String, String> env, String... args) throws Exception {
        List<String> cmd = new java.util.ArrayList<>();
        cmd.add(ROOT.resolve("scripts/injectors/observe-load.sh").toString());
        cmd.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
        pb.environment().putAll(env);
        long t0 = System.nanoTime();
        Process p = pb.start();
        boolean done = p.waitFor(30, TimeUnit.SECONDS);
        if (!done) {
            p.destroyForcibly();
        }
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        return new Out(done ? p.exitValue() : -1, out, (System.nanoTime() - t0) / 1_000_000);
    }

    int samplesRead() throws IOException {
        return Integer.parseInt(Files.readString(tmp.resolve("n")).strip());
    }

    @Test
    @DisplayName("REQ-125: expect-active 는 cpu 임계값 이상 2회 연속(85, 90)이면 active")
    void cpuTwoInARowIsActive() throws Exception {
        Out o = run(fakeDocker("true", "85.00%|700MiB / 1GiB", "90.10%|700MiB / 1GiB", "10.00%|700MiB / 1GiB"),
                "cpu", "svc", "expect-active", "80");
        assertThat(o.exit()).as(o.out()).isZero();
        assertThat(o.out()).isEqualTo("active");
        assertThat(samplesRead()).isEqualTo(2);
    }

    @Test
    @DisplayName("REQ-125: expect-active 에서 연속이 끊기면 처음부터 센다(85, 10, 90, 95 → 4개째에 active)")
    void streakResets() throws Exception {
        Out o = run(fakeDocker("true", "85%|1MiB / 1GiB", "10%|1MiB / 1GiB", "90%|1MiB / 1GiB", "95%|1MiB / 1GiB"),
                "cpu", "svc", "expect-active", "80");
        assertThat(o.out()).isEqualTo("active");
        assertThat(samplesRead()).isEqualTo(4);
    }

    @Test
    @DisplayName("REQ-125: expect-active 에서 임계값 이상을 기한(25초, 테스트 3초) 안에 못 보면 clean")
    void activeDeadlineGivesClean() throws Exception {
        Out o = run(fakeDocker("true", "10.00%|700MiB / 1GiB"), "cpu", "svc", "expect-active", "80");
        assertThat(o.exit()).as(o.out()).isZero();
        assertThat(o.out()).isEqualTo("clean");
        assertThat(o.ms()).isBetween(2_000L, 8_000L);
    }

    @Test
    @DisplayName("REQ-125: expect-clean 은 임계값 미만 3회 연속이면 clean, 기한 안에 못 보면 active")
    void cleanThreeInARow() throws Exception {
        Out o = run(fakeDocker("true", "90%|1MiB / 1GiB", "10%|1MiB / 1GiB", "10%|1MiB / 1GiB", "10%|1MiB / 1GiB"),
                "cpu", "svc", "expect-clean", "80");
        assertThat(o.out()).isEqualTo("clean");
        assertThat(samplesRead()).isEqualTo(4);
        Files.delete(tmp.resolve("n"));
        Out busy = run(fakeDocker("true", "10%|1MiB / 1GiB", "10%|1MiB / 1GiB", "90%|1MiB / 1GiB"),
                "cpu", "svc", "expect-clean", "80");
        assertThat(busy.out()).as("2회 미만 뒤 다시 임계값 이상 → 기한 초과").isEqualTo("active");
    }

    @Test
    @DisplayName("REQ-125: 컨테이너가 없거나 멈췄으면 어느 모드든 clean")
    void missingOrStoppedIsClean() throws Exception {
        assertThat(run(fakeDocker(null, "99%|1MiB / 1GiB"), "cpu", "svc", "expect-active", "80").out()).isEqualTo("clean");
        assertThat(run(fakeDocker("false", "99%|1MiB / 1GiB"), "cpu", "svc", "expect-clean", "80").out())
                .isEqualTo("clean");
    }

    @Test
    @DisplayName("Review Focus 3: '--'·빈 샘플(시작 직후)은 오류가 아니라 임계값 미만으로 본다")
    void dashSampleIsBelowThreshold() throws Exception {
        Out o = run(fakeDocker("true", "--|-- / --", "EMPTY", "85%|1MiB / 1GiB", "90%|1MiB / 1GiB"),
                "cpu", "svc", "expect-active", "80");
        assertThat(o.exit()).as(o.out()).isZero();
        assertThat(o.out()).isEqualTo("active");
        assertThat(samplesRead()).isEqualTo(4);
    }

    @Test
    @DisplayName("REQ-125: mem 임계값은 MiB — '700MiB / 1GiB' 를 700 으로 읽는다(683 이상 active, 701 미만)")
    void memParsedInMib() throws Exception {
        assertThat(run(fakeDocker("true", "1%|700MiB / 1GiB"), "mem", "svc", "expect-active", "683").out())
                .isEqualTo("active");
        Files.delete(tmp.resolve("n"));
        assertThat(run(fakeDocker("true", "1%|700MiB / 1GiB"), "mem", "svc", "expect-active", "701").out())
                .isEqualTo("clean");
        Files.delete(tmp.resolve("n"));
        assertThat(run(fakeDocker("true", "1%|1.2GiB / 2GiB"), "mem", "svc", "expect-active", "1228").out())
                .isEqualTo("active");
        Files.delete(tmp.resolve("n"));
        assertThat(run(fakeDocker("true", "1%|587MiB / 1GiB"), "mem", "svc", "expect-clean", "587").out())
                .as("cleanMb 와 같으면 미만이 아니다").isEqualTo("active");
    }

    @Test
    @DisplayName("observe-load 인자 오류는 exit 2 와 사용법")
    void badArgs() throws Exception {
        Map<String, String> env = fakeDocker("true", "1%|1MiB / 1GiB");
        for (String[] a : List.of(new String[] {"disk", "svc", "expect-active", "80"},
                new String[] {"cpu", "svc", "expect-maybe", "80"}, new String[] {"cpu", "svc", "expect-active", "x"},
                new String[] {"cpu", "svc"})) {
            Out o = run(env, a);
            assertThat(o.exit()).as(String.join(" ", a)).isEqualTo(2);
            assertThat(o.out()).contains("usage:");
        }
    }
}
