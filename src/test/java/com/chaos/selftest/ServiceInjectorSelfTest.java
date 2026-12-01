package com.chaos.selftest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.chaos.config.CommandInjectorConfig;
import com.chaos.config.ConfigLoader;
import com.chaos.config.HarnessConfig;
import com.chaos.config.HookConfig;
import com.chaos.config.TargetConfig;
import com.chaos.config.Wiring;
import com.chaos.image.Proc;
import com.chaos.injector.FaultHandle;
import com.chaos.injector.FaultInjector;
import com.chaos.injector.FaultKind;
import com.chaos.injector.FaultSpec;
import com.chaos.injector.Injectors;
import com.chaos.injector.UnsupportedFaultException;
import com.chaos.injector.Verification;
import com.chaos.injector.VerifyMode;
import com.chaos.report.RunContext;
import com.chaos.support.ChaosStack;
import com.chaos.support.Dependency;
import com.chaos.support.HttpProbe;
import com.chaos.support.ServiceSelfTestTag;
import com.chaos.support.VariantImages;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * 서비스 스택 self-test(REQ-086~092). selfTest: service 주입기마다 대상 스택 1개를 띄우고 지원 종류를 차례로
 * 주입 → 확인 → HTTP 증상 → 원복 → 깨끗함 → baseline 복귀를 확인한다. 미지원 종류는 UnsupportedFaultException.
 */
@ServiceSelfTestTag
class ServiceInjectorSelfTest {

    static final HarnessConfig CFG = ConfigLoader.loadDefault();
    static final Duration PER_KIND = Duration.ofSeconds(150);

    static Stream<String> injectors() {
        return SelfTestEnumeration.serviceInjectors(CFG).stream();
    }

    static TargetConfig targetFor(CommandInjectorConfig c) {
        return c.selfTestTarget() != null ? CFG.target(c.selfTestTarget()) : CFG.publicTargets().get(0);
    }

    static FaultSpec spec(FaultKind k) {
        return switch (k) {
            case DOWN_REFUSE -> FaultSpec.down(Dependency.DB);
            case DOWN_BLACKHOLE -> FaultSpec.blackhole(Dependency.DB);
            case LATENCY -> FaultSpec.latency(Dependency.DB, 1500);
            case RESET -> FaultSpec.reset(Dependency.DB);
            case TIMEOUT -> FaultSpec.timeout(Dependency.DB, 1000);
            case BANDWIDTH -> FaultSpec.bandwidth(Dependency.DB, 50);
            case CALL_ERROR -> FaultSpec.callError(Dependency.DB);
            // 자원 장애는 SERVICE 대상이다(3단계). 의존성 self-test 에서는 미지원 경로로만 쓰인다
            case CPU_SATURATE -> FaultSpec.cpuSaturate(4);
            case MEM_PRESSURE -> FaultSpec.memPressure(335544320L, 85, 683, 587);
        };
    }

    static int helperCount(String stackId) {
        Proc p = Proc.run(Path.of("."), List.of("docker", "ps", "-aq", "--filter", "label=chaos.stack=" + stackId));
        return (int) p.out().lines().filter(l -> !l.isBlank()).count();
    }

    static long prepareRows(String injector, String stackId) throws Exception {
        Path j = RunContext.current().dir().resolve("journal.jsonl");
        if (!Files.exists(j)) {
            return 0;
        }
        return Files.readAllLines(j).stream().filter(l -> l.contains("\"source\":\"prepare\"")
                && l.contains("\"injector\":\"" + injector + "\"") && l.contains("\"stackId\":\"" + stackId + "\"")).count();
    }

    @ParameterizedTest(name = "[{0}]", allowZeroInvocations = true)
    @MethodSource("injectors")
    void injectorPassesOnServiceStack(String name) throws Exception {
        CommandInjectorConfig c = (CommandInjectorConfig) CFG.injectors().get(name);
        TargetConfig target = targetFor(c);
        FaultInjector inj = Injectors.create(name, CFG);
        String stackId;
        try (ChaosStack stack = ChaosStack.forTarget(target, Map.of(Dependency.DB, Wiring.DIRECT), inj)) {
            stack.start();
            stackId = stack.stackId();
            String base = stack.baseUri();
            String path = target.stimulus();
            // 기동 직후 첫 요청은 JIT·풀 준비로 느리다(CI 실측) — 3번 찔러 가장 빠른 응답을 기준으로 삼는다
            HttpProbe.Result warmest = null;
            for (int i = 0; i < 3; i++) {
                HttpProbe.Result r = HttpProbe.probe(base, path, 15);
                assertThat(r.isHttpStatus()).as("baseline " + r).isTrue();
                if (warmest == null || r.ms() < warmest.ms()) {
                    warmest = r;
                }
            }
            HttpProbe.Result baseline = warmest;

            // REQ-068: 변형 이미지로 떴는가
            if (c.service() != null && c.service().imageVariant() != null) {
                String variantId = Proc.run(Path.of("."), List.of("docker", "image", "inspect", "-f", "{{.Id}}",
                        VariantImages.resolve(target.image(), c.service().imageVariant()))).out().strip();
                assertThat(stack.serviceImageId()).isEqualTo(variantId);
            }
            // REQ-071/090: prepare 행 수(stack 범위 1, dependency 범위 = 의존성 수)
            assertThat(inj.prepareFailure()).as("prepare 실패").isEmpty();
            if (c.prepare() != null) {
                long expected = c.prepare().scope() == HookConfig.Scope.STACK ? 1 : stack.context().dependencies().size();
                assertThat(prepareRows(name, stackId)).isEqualTo(expected);
                if (c.prepare().scope() == HookConfig.Scope.DEPENDENCY) {
                    // REQ-089: 의존성마다 사이드카가 prepare 에서 생긴다
                    assertThat(helperCount(stackId)).as("prepare 후 보조 컨테이너").isGreaterThanOrEqualTo((int) expected);
                }
            }
            String depContainer = stack.context().vars(Dependency.DB).get("dep.container");

            for (FaultKind kind : FaultKind.values()) {
                if (!inj.supported(Dependency.DB).contains(kind)) {
                    assertThatThrownBy(() -> inj.inject(spec(kind))).as(name + " " + kind)
                            .isInstanceOf(UnsupportedFaultException.class);
                    continue;
                }
                java.util.Map<String, String> vars = stack.context().vars(Dependency.DB);
                assertTimeoutPreemptively(PER_KIND, () -> exercise(name, inj, c, kind, base, path, baseline, stackId,
                                depContainer, vars),
                        "[" + name + "] " + kind + " 가 " + PER_KIND.toSeconds() + "s 안에 끝나지 않았다");
            }
        }
        // REQ-073/089: 스택 종료 후 보조 컨테이너가 남지 않는다
        assertThat(helperCount(stackId)).as("스택 종료 후 chaos.stack=" + stackId + " 잔존").isZero();
    }

    private static void exercise(String name, FaultInjector inj, CommandInjectorConfig c, FaultKind kind, String base,
                                 String path, HttpProbe.Result baseline, String stackId, String depContainer,
                                 java.util.Map<String, String> recoverVars) {
        String what = "[" + name + "] " + kind;
        FaultHandle h = inj.inject(spec(kind));
        try {
            assertThat(h.verifyActive()).as(what + " verifyActive").isEqualTo(Verification.ACTIVE);
            // REQ-073: 도구 보조 컨테이너에는 세 라벨이 있다
            Proc helpers = Proc.run(Path.of("."), List.of("docker", "ps", "-q", "--filter", "label=chaos.stack=" + stackId,
                    "--filter", "label=chaos.helper=true", "--filter", "label=test-run=" + ChaosStack.RUN_ID));
            assertThat(helpers.ok()).as(what + " docker ps: " + helpers.out()).isTrue();
            long labeled = helpers.out().lines().filter(l -> !l.isBlank()).count();
            assertThat(SelfTestEnumeration.helperLabelProblem(labeled, helperCount(stackId),
                    SelfTestEnumeration.expectsLiveHelper(c))).as(what + " 보조 컨테이너 라벨").isEmpty();
            if ("pumba".equals(name) && kind == FaultKind.LATENCY) {
                // REQ-088: --jitter 0 이면 qdisc 에 지터 항목이 없다("delay 1.5s" 뒤에 숫자가 없다)
                String q = Proc.run(Path.of("."), List.of("scripts/injectors/pumba.sh", "qdisc", depContainer,
                        ChaosStack.RUN_ID, stackId)).out();
                assertThat(q).as(what + " qdisc").contains("delay").doesNotContainPattern("delay \\S+\\s+\\d");
            }
            switch (kind) {
                case LATENCY -> {
                    HttpProbe.Result r = HttpProbe.probe(base, path, 40);
                    assertThat(!r.responded() || r.ms() >= baseline.ms() + 1000).as(what + " 지연 증상 " + r).isTrue();
                }
                case CALL_ERROR -> {
                    HttpProbe.Result r = HttpProbe.probe(base, path, 15);
                    assertThat(r.status()).as(what + " 5xx " + r).isBetween(500, 599);
                }
                default -> {
                    HttpProbe.Result r = HttpProbe.probe(base, path, 15);
                    assertThat(r.status() >= 200 && r.status() < 300).as(what + " 비-2xx " + r).isFalse();
                }
            }
        } finally {
            h.close();
        }
        assertThat(inj.verifyClean(Dependency.DB)).as(what + " verifyClean").isEqualTo(Verification.INACTIVE);
        // 원복 멱등성(Review Focus 2): 걸린 장애가 없어도 recover 를 한 번 더 실행하면 성공하고 여전히 깨끗하다
        com.chaos.config.FaultCommandConfig fc = c.faults().get(kind).orElseThrow();
        java.util.Map<String, String> vars = new java.util.HashMap<>(recoverVars);
        spec(kind).params().forEach((k, v) -> vars.put("fault." + k, String.valueOf(v)));
        List<String> again = new java.util.ArrayList<>(com.chaos.config.Substitution.chaosVars(fc.recover(), vars));
        if (again.get(0).contains("/") && !Path.of(again.get(0)).isAbsolute()) {
            again.set(0, CFG.root().resolve(again.get(0)).toString());
        }
        Proc second = Proc.run(CFG.root(), again);
        assertThat(second.ok()).as(what + " 두 번째 recover: " + second.out()).isTrue();
        assertThat(inj.verifyClean(Dependency.DB)).as(what + " 두 번째 recover 뒤 verifyClean").isEqualTo(Verification.INACTIVE);
        if (inj.verifyMode() == VerifyMode.SELF_REPORTED) {
            assertThat(c.faults().get(kind).orElseThrow().verifyCleanExpect()).as(what + " self-reported 는 clean 을 문자 그대로 요구")
                    .isEqualTo("clean");
        }
        assertThat(HttpProbe.awaitBaseline(base, path, baseline.status(), 30)).as(what + " baseline 복귀").isTrue();
    }
}
