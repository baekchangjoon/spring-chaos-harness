package com.chaos.tools;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.Unit;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 어댑터 스크립트의 결정적 로직(Docker 없음): 가짜 docker 를 PATH 앞에 두거나 WireMock 으로 actuator 를 흉내낸다. */
@Unit
class AdapterScriptTest {

    static final Path ROOT = Path.of(System.getProperty("user.dir")).toAbsolutePath();

    @TempDir
    Path tmp;

    record Out(int exit, String out, long ms) {
    }

    Out run(Map<String, String> env, String... argv) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(argv));
        cmd.set(0, ROOT.resolve(cmd.get(0)).toString());
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
        pb.environment().putAll(env);
        long t0 = System.nanoTime();
        Process p = pb.start();
        boolean done = p.waitFor(60, TimeUnit.SECONDS);
        if (!done) {
            p.destroyForcibly();
        }
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new Out(done ? p.exitValue() : -1, out, (System.nanoTime() - t0) / 1_000_000);
    }

    /** body 를 가진 가짜 docker 를 tmp/bin 에 만들고 PATH 를 돌려준다. */
    Map<String, String> fakeDocker(String body) throws IOException {
        Path bin = Files.createDirectories(tmp.resolve("bin"));
        Path d = bin.resolve("docker");
        Files.writeString(d, "#!/bin/sh\n" + body + "\n");
        d.toFile().setExecutable(true);
        return Map.of("PATH", bin + ":" + System.getenv("PATH"));
    }

    @Test
    @DisplayName("REQ-091: cm4sb status 는 active/clean/mismatch 3상태이고 assault 내용까지 비교한다")
    void cm4sbStatusThreeStates() throws Exception {
        WireMockServer wm = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wm.start();
        try {
            Map<String, String> env = Map.of("CM4SB_BASE_URL", "http://localhost:" + wm.port());
            stub(wm, "{\"enabled\":true}", "{\"latencyActive\":true,\"latencyRangeStart\":3000,\"latencyRangeEnd\":3000,\"exceptionsActive\":false}");
            assertThat(run(env, "scripts/injectors/cm4sb.sh", "status", "c", "0", "latency", "3000").out().strip()).isEqualTo("active");
            assertThat(run(env, "scripts/injectors/cm4sb.sh", "status", "c", "0", "latency", "1500").out().strip()).isEqualTo("mismatch");
            stub(wm, "{\"enabled\":true}", "{\"latencyActive\":false,\"exceptionsActive\":true}");
            assertThat(run(env, "scripts/injectors/cm4sb.sh", "status", "c", "0", "latency", "3000").out().strip()).isEqualTo("mismatch");
            assertThat(run(env, "scripts/injectors/cm4sb.sh", "status", "c", "0", "error").out().strip()).isEqualTo("active");
            stub(wm, "{\"enabled\":false}", "{\"latencyActive\":true,\"exceptionsActive\":false}");
            assertThat(run(env, "scripts/injectors/cm4sb.sh", "status", "c", "0", "latency", "3000").out().strip()).isEqualTo("clean");
        } finally {
            wm.stop();
        }
    }

    private static void stub(WireMockServer wm, String status, String assaults) {
        wm.resetAll();
        wm.stubFor(get(urlEqualTo("/actuator/chaosmonkey/status")).willReturn(aResponse().withBody(status)));
        wm.stubFor(get(urlEqualTo("/actuator/chaosmonkey/assaults")).willReturn(aResponse().withBody(assaults)));
    }

    @Test
    @DisplayName("REQ-092: Pumba 장애가 대기 상한 안에 관측되지 않으면 inject 가 실패로 끝난다")
    void pumbaInjectFailsWhenNeverObserved() throws Exception {
        Map<String, String> env = new java.util.HashMap<>(fakeDocker("""
                case "$1 $2" in
                  "inspect -f") case "$3" in *Name*) echo /db-name ;; *) echo "Error: No such object: $4" >&2; exit 1 ;; esac ;;
                  "run -d") echo cid ;;
                  "run --rm") echo "qdisc noqueue 0: root refcnt 2" ;;
                  *) exit 0 ;;
                esac
                """));
        env.put("CHAOS_WAIT_ACTIVE_SECONDS", "2");
        Out o = run(env, "scripts/injectors/pumba.sh", "latency", "dbid", "run", "stk", "1500");
        assertThat(o.exit()).as(o.out()).isNotZero();
        assertThat(o.out()).contains("관측되지 않았다");
        assertThat(o.ms()).as("대기 상한 2초 + 3초 안").isLessThan(2_000 + 3_000);
    }

    @Test
    @DisplayName("Review Focus 2: 걸린 장애가 없어도 recover 는 성공하고(멱등), Docker 오류는 실패로 전파된다")
    void recoverIsIdempotent() throws Exception {
        Map<String, String> ok = fakeDocker("exit 0");
        assertThat(run(ok, "scripts/injectors/netem.sh", "recover", "db", "3306", "run", "stk").exit()).isZero();
        assertThat(run(ok, "scripts/injectors/netem.sh", "recover", "db", "3306", "run", "stk").exit()).isZero();
        Map<String, String> down = fakeDocker("echo 'Cannot connect to the Docker daemon at unix:///var/run/docker.sock' >&2; exit 1");
        assertThat(run(down, "scripts/injectors/netem.sh", "recover", "db", "3306", "run", "stk").exit()).isNotZero();
        assertThat(run(down, "scripts/injectors/pumba.sh", "recover", "db", "run", "stk").exit()).isNotZero();
    }

    @Test
    @DisplayName("어댑터 규약: 알 수 없는 action 은 exit 2 와 사용법")
    void unknownActionFails() throws Exception {
        Map<String, String> env = fakeDocker("exit 0");
        for (String s : List.of("netem.sh", "pumba.sh", "chaosblade-net.sh", "chaosblade-jvm.sh", "cm4sb.sh")) {
            Out o = run(env, "scripts/injectors/" + s, "foo", "a", "b", "c", "d", "e");
            assertThat(o.exit()).as(s + ": " + o.out()).isEqualTo(2);
            assertThat(o.out()).as(s).contains("usage:");
        }
    }

    @Test
    @DisplayName("REQ-089: 컨테이너가 없을 때 Docker 가 소문자 'no such object' 를 내도 '없음'으로 처리한다")
    void missingContainerLowercaseMessage() throws Exception {
        Map<String, String> env = fakeDocker("""
                case "$1" in
                  inspect) echo "[]"; echo "error: no such object: $4" >&2; exit 1 ;;
                  *) exit 0 ;;
                esac
                """);
        Out o = run(env, "scripts/injectors/pumba.sh", "recover", "db", "run", "stk");
        assertThat(o.exit()).as(o.out()).isZero();
        Out c = run(env, "scripts/injectors/chaosblade-net.sh", "cleanup", "db", "3306", "run", "stk");
        assertThat(c.exit()).as(c.out()).isZero();
    }

    @Test
    @DisplayName("리뷰 I1: Pumba 실패 경로는 SIGTERM(docker stop)으로 끝내 qdisc 를 지우게 한 뒤 컨테이너를 지운다")
    void pumbaFailurePathStopsBeforeRemove() throws Exception {
        Path log = tmp.resolve("docker.log");
        Map<String, String> env = new java.util.HashMap<>(fakeDocker("""
                echo "$*" >> '%1$s'
                state='%1$s.created'
                case "$1 $2" in
                  "inspect -f") case "$3" in
                      *Name*) echo /db-name ;;
                      *) if [ -f "$state" ]; then echo cid; else echo "Error: No such object: $4" >&2; exit 1; fi ;;
                    esac ;;
                  "run -d") touch "$state"; echo cid ;;
                  "run --rm") echo "qdisc noqueue 0: root refcnt 2" ;;
                  "rm -f") rm -f "$state" ;;
                  *) exit 0 ;;
                esac
                """.formatted(log)));
        env.put("CHAOS_WAIT_ACTIVE_SECONDS", "1");
        run(env, "scripts/injectors/pumba.sh", "latency", "dbid", "run", "stk", "1500");
        List<String> calls = Files.readAllLines(log);
        int stop = -1;
        int rm = -1;
        for (int i = 0; i < calls.size(); i++) {
            if (calls.get(i).startsWith("stop ")) {
                stop = i;
            }
            if (calls.get(i).startsWith("rm -f pumba-")) {
                rm = i;
            }
        }
        assertThat(stop).as("docker stop 호출: " + calls).isGreaterThanOrEqualTo(0);
        assertThat(rm).isGreaterThan(stop);
    }

    @Test
    @DisplayName("리뷰 I3: ChaosBlade 사이드카가 없으면 status 는 clean 이 아니고 recover 는 실패한다(장애는 의존성 netns 에 남을 수 있다)")
    void chaosbladeNetMissingSidecarIsNotClean() throws Exception {
        Map<String, String> env = fakeDocker("""
                case "$1" in
                  inspect) echo "error: no such object: $4" >&2; exit 1 ;;
                  *) exit 0 ;;
                esac
                """);
        assertThat(run(env, "scripts/injectors/chaosblade-net.sh", "status", "db", "3306", "run", "stk", "latency")
                .out().strip()).isEqualTo("mismatch");
        assertThat(run(env, "scripts/injectors/chaosblade-net.sh", "recover", "db", "3306", "run", "stk").exit())
                .isNotZero();
        assertThat(run(env, "scripts/injectors/chaosblade-net.sh", "cleanup", "db", "3306", "run", "stk").exit())
                .isZero();
    }

    /** stderr 만 따로 모은다(진단 메시지가 stderr 로 나가는지 본다). */
    Out runStderr(Map<String, String> env, String... argv) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(argv));
        cmd.set(0, ROOT.resolve(cmd.get(0)).toString());
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectOutput(ProcessBuilder.Redirect.DISCARD);
        pb.environment().putAll(env);
        long t0 = System.nanoTime();
        Process p = pb.start();
        String err = new String(p.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
        boolean done = p.waitFor(60, TimeUnit.SECONDS);
        if (!done) {
            p.destroyForcibly();
        }
        return new Out(done ? p.exitValue() : -1, err, (System.nanoTime() - t0) / 1_000_000);
    }

    @Test
    @DisplayName("리뷰 minor: 도구 명령이 실패하면 set -e 로 조용히 끝나지 않고 진단(도구 출력 포함)을 stderr 에 남기며 실패한다")
    void toolFailurePrintsDiagnostic() throws Exception {
        // blade 는 실패 JSON 을 stdout 에 내고 non-zero 로 끝난다 — $(...) 안에 갇혀 사라지면 안 된다
        Map<String, String> env = fakeDocker("""
                case "$1" in
                  inspect) echo cid ;;
                  exec) echo '{"code":604,"success":false,"error":"blade-boom"}'; exit 1 ;;
                  *) exit 0 ;;
                esac
                """);
        List<String[]> cases = List.of(
                new String[] {"scripts/injectors/chaosblade-jvm.sh", "latency", "svc", "3000"},
                new String[] {"scripts/injectors/chaosblade-jvm.sh", "prepare", "svc"},
                new String[] {"scripts/injectors/chaosblade-net.sh", "latency", "db", "3306", "run", "stk", "3000"});
        for (String[] argv : cases) {
            Out o = runStderr(env, argv);
            assertThat(o.exit()).as(String.join(" ", argv)).isNotZero();
            assertThat(o.out()).as(String.join(" ", argv)).contains("실패").contains("blade-boom");
        }
    }
}
