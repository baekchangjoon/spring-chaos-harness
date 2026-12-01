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
        for (String s : List.of("netem.sh", "pumba.sh", "chaosblade-net.sh", "chaosblade-jvm.sh", "cm4sb.sh",
                "observe-load.sh", "shell-stress.sh", "stress-ng.sh", "chaosblade-res.sh", "pumba-stress.sh")) {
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
                new String[] {"scripts/injectors/chaosblade-jvm.sh", "latency", "svc", "3000", "mysql"},
                new String[] {"scripts/injectors/chaosblade-jvm.sh", "prepare", "svc"},
                new String[] {"scripts/injectors/chaosblade-net.sh", "latency", "db", "3306", "run", "stk", "3000"});
        for (String[] argv : cases) {
            Out o = runStderr(env, argv);
            assertThat(o.exit()).as(String.join(" ", argv)).isNotZero();
            assertThat(o.out()).as(String.join(" ", argv)).contains("실패").contains("blade-boom");
        }
    }

    // ------------------------------------------------------------ 3단계 자원 어댑터(REQ-131·132·136)

    /**
     * 자원 어댑터용 가짜 docker: 모든 호출을 log 에 남기고, 컨테이너 상태(running=true|false|missing)를 흉내낸다.
     * exec 는 스크립트 안의 "echo $!" 개수만큼 PID 를 내고, blade create 는 성공 JSON 을 낸다.
     */
    Map<String, String> resourceDocker(String running, Path log) throws IOException {
        String inspect = switch (running) {
            case "missing" -> "echo \"Error: No such object: $4\" >&2; exit 1";
            default -> "case \"$3\" in *Running*) echo " + running + " ;; *Name*) echo /svc-name ;; *) echo svc-full-id ;; esac";
        };
        Map<String, String> env = new java.util.HashMap<>(fakeDocker("""
                printf '%%s\\n' "$*" >> '%s'
                case "$1" in
                  inspect) %s ;;
                  exec)
                    case "$*" in
                      *" create "*) echo '{"code":200,"success":true,"result":"uid-1"}' ;;
                      *setsid*) n=$(printf '%%s' "$*" | grep -o 'echo [$]!' | wc -l); i=0
                        while [ "$i" -lt "$n" ]; do i=$((i + 1)); echo "90$i"; done ;;
                    esac ;;
                  ps) if [ -f '%s.helper' ]; then echo helper-1; fi ;;
                  run) touch '%s.helper'; echo cid ;;
                  *) exit 0 ;;
                esac
                """.formatted(log, inspect, log, log)));
        env.put("CHAOS_STATE_DIR", tmp.resolve("state").toString());
        env.put("CHAOS_WAIT_ACTIVE_SECONDS", "2");
        return env;
    }

    static long count(String haystack, String needle) {
        return (haystack.length() - haystack.replace(needle, "").length()) / needle.length();
    }

    @Test
    @DisplayName("REQ-132: 자원 어댑터는 workers=4·bytes·pct=85 를 도구 인자로 조립한다")
    void resourceAdapterArgs() throws Exception {
        Path log = tmp.resolve("docker.log");
        Map<String, String> env = resourceDocker("true", log);
        String bytes = "335544320";
        List<String[]> calls = List.of(
                new String[] {"scripts/injectors/shell-stress.sh", "inject", "svc", "cpu", "4"},
                new String[] {"scripts/injectors/shell-stress.sh", "inject", "svc", "mem", bytes, "85"},
                new String[] {"scripts/injectors/stress-ng.sh", "inject", "svc", "cpu", "4"},
                new String[] {"scripts/injectors/stress-ng.sh", "inject", "svc", "mem", bytes, "85"},
                new String[] {"scripts/injectors/chaosblade-res.sh", "inject", "svc", "cpu", "4"},
                new String[] {"scripts/injectors/chaosblade-res.sh", "inject", "svc", "mem", bytes, "85"},
                new String[] {"scripts/injectors/pumba-stress.sh", "inject", "svc", "run", "stk", "cpu", "4"},
                new String[] {"scripts/injectors/pumba-stress.sh", "inject", "svc", "run", "stk", "mem", bytes, "85"});
        StringBuilder all = new StringBuilder();
        for (String[] argv : calls) {
            Files.deleteIfExists(log);
            Out o = run(env, argv);
            assertThat(o.exit()).as(String.join(" ", argv) + ": " + o.out()).isZero();
            String l = Files.readString(log);
            all.append(String.join(" ", argv)).append(" => ").append(l).append('\n');
            run(env, recoverArgv(argv)); // 다음 inject 가 이전 상태를 보지 않게
        }
        String[] per = all.toString().split("\n(?=scripts/)");
        assertThat(count(per[0], "while :; do :; done")).as("shell-stress 루프 4개").isEqualTo(4);
        assertThat(per[1]).contains("head -c " + bytes + " /dev/zero | tail | sleep 3600");
        assertThat(per[2]).contains("/tmp/chaos-stress-ng --cpu 4 --cpu-load 100 --timeout 120s");
        assertThat(per[3]).contains("/tmp/chaos-stress-ng --vm 1 --vm-bytes " + bytes + " --vm-keep --timeout 120s");
        assertThat(per[4]).contains("blade create cpu fullload --cpu-count 4 --cpu-percent 100");
        assertThat(per[5]).contains("blade create mem load --mode ram --mem-percent 85");
        // --inject-cgroup: stress-ng 를 대상 cgroup 안에서 돌려 부하가 대상 docker stats 에 합산되게 한다(CI systemd 드라이버)
        assertThat(per[6]).contains("stress --duration 120s --inject-cgroup --stress-image ")
                .contains("--stressors --cpu 4 --cpu-load 100 svc-name");
        assertThat(per[7]).contains("stress --duration 120s --inject-cgroup --stress-image ")
                .contains("--stressors --vm 1 --vm-bytes " + bytes + " --vm-keep svc-name");
    }

    static String[] recoverArgv(String[] inject) {
        if (inject[0].endsWith("pumba-stress.sh")) {
            return new String[] {inject[0], "recover", inject[2], inject[3], inject[4]};
        }
        return new String[] {inject[0], "recover", inject[2]};
    }

    static final List<String[]> RECOVERS = List.of(
            new String[] {"scripts/injectors/shell-stress.sh", "recover", "svc"},
            new String[] {"scripts/injectors/stress-ng.sh", "recover", "svc"},
            new String[] {"scripts/injectors/chaosblade-res.sh", "recover", "svc"},
            new String[] {"scripts/injectors/pumba-stress.sh", "recover", "svc", "run", "stk"});

    @Test
    @DisplayName("REQ-131: 자원 어댑터 recover 는 두 번 해도 모두 exit 0 이다")
    void resourceRecoverTwice() throws Exception {
        Path log = tmp.resolve("docker.log");
        Map<String, String> env = resourceDocker("true", log);
        run(env, "scripts/injectors/shell-stress.sh", "inject", "svc", "cpu", "2");
        run(env, "scripts/injectors/chaosblade-res.sh", "inject", "svc", "cpu", "2");
        for (String[] argv : RECOVERS) {
            assertThat(run(env, argv).exit()).as(String.join(" ", argv) + " 1회").isZero();
            assertThat(run(env, argv).exit()).as(String.join(" ", argv) + " 2회").isZero();
        }
        assertThat(Files.readString(log)).contains("blade destroy uid-1");
    }

    @Test
    @DisplayName("REQ-131: 대상 컨테이너가 멈췄거나 없으면 recover 는 exit 0 이고 상태 파일을 지운다(사망 컨테이너에 exec 하지 않는다)")
    void stoppedContainerRecoverSucceeds() throws Exception {
        for (String state : List.of("false", "missing")) {
            Path log = tmp.resolve("docker-" + state + ".log");
            Map<String, String> env = resourceDocker(state, log);
            Path dir = Files.createDirectories(tmp.resolve("state"));
            for (String tool : List.of("shell-stress", "stress-ng", "chaosblade-res")) {
                Files.writeString(dir.resolve(tool + "-svc.state"), "123\n");
            }
            for (String[] argv : RECOVERS) {
                Out o = run(env, argv);
                assertThat(o.exit()).as(state + " " + String.join(" ", argv) + ": " + o.out()).isZero();
            }
            try (var s = Files.list(dir)) {
                assertThat(s.toList()).as(state + " 상태 파일").isEmpty();
            }
            assertThat(Files.exists(log) ? Files.readString(log) : "").doesNotContain("exec ");
        }
    }

    @Test
    @DisplayName("REQ-131: 도구 명령이 실패하면 non-zero 이고 stderr 에 진단(도구 출력 포함)을 남긴다")
    void resourceToolFailureDiagnosed() throws Exception {
        Map<String, String> env = new java.util.HashMap<>(fakeDocker("""
                case "$1" in
                  inspect) case "$3" in *Running*) echo true ;; *) echo svc ;; esac ;;
                  exec) case "$*" in *" test -x "*) exit 0 ;; esac; echo 'tool-boom' >&2; exit 1 ;;
                  run) echo 'pumba-boom' >&2; exit 1 ;;
                  *) exit 0 ;;
                esac
                """));
        env.put("CHAOS_STATE_DIR", tmp.resolve("state").toString());
        List<String[]> cases = List.of(
                new String[] {"scripts/injectors/shell-stress.sh", "inject", "svc", "cpu", "4"},
                new String[] {"scripts/injectors/stress-ng.sh", "inject", "svc", "cpu", "4"},
                new String[] {"scripts/injectors/chaosblade-res.sh", "inject", "svc", "cpu", "4"},
                new String[] {"scripts/injectors/pumba-stress.sh", "inject", "svc", "run", "stk", "cpu", "4"});
        for (String[] argv : cases) {
            Out o = runStderr(env, argv);
            assertThat(o.exit()).as(String.join(" ", argv)).isNotZero();
            assertThat(o.out()).as(String.join(" ", argv)).contains("실패").containsAnyOf("tool-boom", "pumba-boom");
        }
    }

    @Test
    @DisplayName("리뷰 I3(3단계): 실행 중인 컨테이너에 docker exec 가 실패하면 자원 어댑터 status 는 clean 을 내지 않고 실패한다")
    void resourceStatusExecFailureIsNotClean() throws Exception {
        Map<String, String> env = new java.util.HashMap<>(fakeDocker("""
                case "$1" in
                  inspect) case "$3" in *Running*) echo true ;; *) echo svc ;; esac ;;
                  exec) echo 'exec-boom' >&2; exit 1 ;;
                  *) exit 0 ;;
                esac
                """));
        env.put("CHAOS_STATE_DIR", tmp.resolve("state").toString());
        Path dir = Files.createDirectories(tmp.resolve("state"));
        for (String tool : List.of("shell-stress", "stress-ng", "chaosblade-res")) {
            Files.writeString(dir.resolve(tool + "-svc.state"), "123\n");
            String script = "scripts/injectors/" + tool + ".sh";
            Out o = run(env, script, "status", "svc");
            assertThat(o.exit()).as(tool + ": " + o.out()).isNotZero();
            assertThat(o.out().lines()).as(tool).doesNotContain("clean", "active");
            assertThat(runStderr(env, script, "status", "svc").out()).as(tool + " 진단").contains("exec-boom");
        }
    }

    @Test
    @DisplayName("REQ-131: 이전 inject 의 PID 파일이 남아 있으면 inject 전에 그 프로세스를 정리하고 PID 파일을 새로 쓴다")
    void leftoverPidFileCleanedBeforeInject() throws Exception {
        Path log = tmp.resolve("docker.log");
        Map<String, String> env = resourceDocker("true", log);
        Path sf = Files.createDirectories(tmp.resolve("state")).resolve("shell-stress-svc.state");
        Files.writeString(sf, "77 88\n");
        Out o = run(env, "scripts/injectors/shell-stress.sh", "inject", "svc", "cpu", "2");
        assertThat(o.exit()).as(o.out()).isZero();
        List<String> calls = Files.readAllLines(log);
        int cleanup = -1;
        int launch = -1;
        for (int i = 0; i < calls.size(); i++) {
            if (calls.get(i).contains("for p in 77 88")) {
                cleanup = i;
            }
            if (calls.get(i).contains("setsid")) {
                launch = i;
            }
        }
        assertThat(cleanup).as("이전 PID 정리: " + calls).isGreaterThanOrEqualTo(0);
        assertThat(launch).isGreaterThan(cleanup);
        assertThat(Files.readString(sf).strip()).isEqualTo("901 902");
    }

    @Test
    @DisplayName("REQ-131: recover 는 /proc/<pid>/cmdline 에 도구 표식이 있는 PID 만 kill 한다(재기동 뒤 PID 재사용 방지)")
    void recoverKillsOnlyMarkedPids() throws Exception {
        Path proc = tmp.resolve("proc");
        Files.createDirectories(proc.resolve("123"));
        Files.createDirectories(proc.resolve("456"));
        Files.write(proc.resolve("123/cmdline"), "sh\0-c\0while :; do :; done\0chaos-shell-stress\0".getBytes(StandardCharsets.UTF_8));
        Files.write(proc.resolve("456/cmdline"), "java\0-jar\0app.jar\0".getBytes(StandardCharsets.UTF_8));
        Path kills = tmp.resolve("kills.log");
        Path fakeKill = tmp.resolve("fakekill");
        Files.writeString(fakeKill, "#!/bin/sh\nprintf '%s\\n' \"$*\" >> '" + kills + "'\n");
        fakeKill.toFile().setExecutable(true);
        // 가짜 docker 의 exec 는 컨테이너 안 스크립트를 로컬에서 실행한다(/proc·kill 은 재정의)
        Map<String, String> env = new java.util.HashMap<>(fakeDocker("""
                case "$1" in
                  inspect) echo true ;;
                  exec) shift; [ "$1" = -d ] && shift; shift; exec "$@" ;;
                  *) exit 0 ;;
                esac
                """));
        env.put("CHAOS_STATE_DIR", tmp.resolve("state").toString());
        env.put("CHAOS_PROC_ROOT", proc.toString());
        env.put("CHAOS_KILL", fakeKill.toString());
        Path sf = Files.createDirectories(tmp.resolve("state")).resolve("shell-stress-svc.state");
        Files.writeString(sf, "123 456\n");
        assertThat(run(env, "scripts/injectors/shell-stress.sh", "status", "svc").out().strip()).isEqualTo("active");
        Out o = run(env, "scripts/injectors/shell-stress.sh", "recover", "svc");
        assertThat(o.exit()).as(o.out()).isZero();
        // 그룹 kill 은 "-TERM -<pgid>" 형식이다. 대상 이미지의 sh(dash) 내장 kill 은 "--" 를 "Illegal number" 로 거부해
        // 파이프라인 자식(tail·sleep)이 살아남고 메모리가 해제되지 않았다(Task 9 REQ-127 실측)
        assertThat(Files.readAllLines(kills)).containsExactly("-TERM -123", "-TERM 123");
        assertThat(sf).doesNotExist();
    }

    @Test
    @DisplayName("REQ-136: chaosblade-jvm.sh 는 db.kind 로 JDBC 대상 클래스를 고르고(mysql·postgres), 다른 값은 진단과 함께 실패한다")
    void chaosbladeJvmDbKind() throws Exception {
        Path log = tmp.resolve("docker.log");
        Map<String, String> env = fakeDocker("""
                printf '%%s\\n' "$*" >> '%s'
                case "$1" in
                  exec) case "$*" in *" create "*) echo '{"code":200,"success":true,"result":"u1"}' ;; esac ;;
                  *) exit 0 ;;
                esac
                """.formatted(log));
        assertThat(run(env, "scripts/injectors/chaosblade-jvm.sh", "latency", "svc", "300", "mysql").exit()).isZero();
        assertThat(Files.readString(log)).contains("--classname com.mysql.cj.jdbc.ClientPreparedStatement --methodname executeQuery");
        Files.delete(log);
        assertThat(run(env, "scripts/injectors/chaosblade-jvm.sh", "error", "svc", "postgres").exit()).isZero();
        assertThat(Files.readString(log)).contains("--classname org.postgresql.jdbc.PgPreparedStatement --methodname executeQuery");
        Out bad = runStderr(env, "scripts/injectors/chaosblade-jvm.sh", "latency", "svc", "300", "oracle");
        assertThat(bad.exit()).isNotZero();
        assertThat(bad.out()).contains("db.kind").contains("oracle");
        assertThat(run(env, "scripts/injectors/chaosblade-jvm.sh", "latency", "svc", "300").exit())
                .as("db.kind 누락은 사용법 오류").isEqualTo(2);
    }
}
