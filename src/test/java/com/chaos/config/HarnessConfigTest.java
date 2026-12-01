package com.chaos.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chaos.injector.FaultKind;
import com.chaos.support.Unit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@Unit
class HarnessConfigTest {

    static final Path ROOT = Path.of(System.getProperty("user.dir")).toAbsolutePath();

    @TempDir
    Path tmp;

    /** 유효한 최소 대상 1개 + toxiproxy 주입기 + DB runs. 테스트마다 일부를 바꿔 쓴다. */
    static final String VALID = """
            version: 1
            targets:
              - name: petclinic
                image: chaos-petclinic:local
                port: 8080
                profile: mysql
                health: /actuator/health
                baseline: /owners?lastName=
                stimulus: /owners?lastName=
                db: { kind: mysql, schema: petclinic, lockTable: owners }
            injectors:
              toxiproxy: { type: toxiproxy }
            runs:
              - { targets: [petclinic], injectors: [toxiproxy], domains: [DB] }
            """;

    private Path write(String yaml) throws IOException {
        Path f = tmp.resolve("c.yaml");
        Files.writeString(f, yaml);
        return f;
    }

    private HarnessConfig load(String yaml) throws IOException {
        return ConfigLoader.load(write(yaml), Map.of(), ROOT);
    }

    private ConfigException fail(String yaml) throws IOException {
        Path f = write(yaml);
        try {
            ConfigLoader.load(f, Map.of(), ROOT);
        } catch (ConfigException e) {
            assertThat(e.file()).isEqualTo(f);
            assertThat(e.getMessage()).contains(f.toString());
            return e;
        }
        throw new AssertionError("ConfigException expected");
    }

    @Test
    @DisplayName("REQ-017: YAML이 정의한 대상만 로드된다")
    void loadsOnlyConfiguredTargets() throws IOException {
        HarnessConfig cfg = load(VALID);
        assertThat(cfg.targets()).extracting(TargetConfig::name).containsExactly("petclinic");
        assertThat(cfg.target("petclinic").db().lockTable()).isEqualTo("owners");
    }

    @Test
    @DisplayName("REQ-017: 루트 설정(6대상)과 공개 설정(petclinic)이 로드된다")
    void rootAndPublicConfigsLoad() {
        HarnessConfig root = ConfigLoader.load(ROOT.resolve("chaos-harness.yaml"), Map.of(), ROOT);
        assertThat(root.targets()).extracting(TargetConfig::name)
                .containsExactlyInAnyOrder("diary", "analytics", "mindgraph", "auth-user", "community", "petclinic");
        HarnessConfig pub = ConfigLoader.load(ROOT.resolve("config/ci-public.yaml"), Map.of(), ROOT);
        assertThat(pub.targets()).extracting(TargetConfig::name).containsExactly("petclinic");
        assertThat(pub.injectors()).containsOnlyKeys("toxiproxy", "docker-pause");
    }

    @Test
    @DisplayName("REQ-107: 모든 대상이 SERVICE 도메인을 가지고 SERVICE 기본 시나리오는 빈 목록이다")
    void serviceDomainOnAllTargets() {
        HarnessConfig root = ConfigLoader.load(ROOT.resolve("chaos-harness.yaml"), Map.of(), ROOT);
        assertThat(root.targets()).allMatch(t -> t.hasDomain(Domain.SERVICE));
        assertThat(com.chaos.plan.ScenarioId.defaults(Domain.SERVICE)).isEmpty();
    }

    static java.util.Set<String> planKeys(HarnessConfig cfg) {
        return com.chaos.plan.RunPlanner.cells(cfg).stream().map(com.chaos.plan.PlannedCell::key)
                .collect(java.util.stream.Collectors.toSet());
    }

    static java.util.Set<String> keyFile(String rel) throws IOException {
        return Files.readAllLines(ROOT.resolve(rel)).stream().filter(l -> !l.isBlank())
                .collect(java.util.stream.Collectors.toSet());
    }

    @Test
    @DisplayName("REQ-112: 기존 설정 5개가 자원 장애 종류를 선언한 채 로드되고 계획 키가 3단계 이전과 같다")
    void existingConfigsLoadWithResourceKinds() throws IOException {
        HarnessConfig root = ConfigLoader.load(ROOT.resolve("chaos-harness.yaml"), Map.of(), ROOT);
        // 루트 = 기준선 74키 + 명시 추가 7키(REQ-022 테스트가 정확한 81키를 고정한다)
        assertThat(planKeys(root)).containsAll(keyFile("src/test/resources/report-fixtures/baseline-keys.txt"))
                .hasSize(81);
        Map<String, String> snap = Map.of(
                "config/ci-public.yaml", "ci-public.keys",
                "config/compare-authuser-local.yaml", "compare-authuser-local.keys",
                "src/test/resources/service-selftest-netem.yaml", "service-selftest-netem.keys");
        for (var e : snap.entrySet()) {
            HarnessConfig cfg = ConfigLoader.load(ROOT.resolve(e.getKey()), Map.of(), ROOT);
            assertThat(planKeys(cfg)).as(e.getKey())
                    .isEqualTo(keyFile("src/test/resources/plan-snapshots/" + e.getValue()));
        }
        HarnessConfig cmp = ConfigLoader.load(ROOT.resolve("config/compare-petclinic.yaml"), Map.of(), ROOT);
        assertThat(planKeys(cmp)).containsAll(keyFile("src/test/resources/plan-snapshots/compare-petclinic-phase2.keys"));
        for (HarnessConfig cfg : List.of(root, cmp)) {
            cfg.injectors().values().stream().filter(CommandInjectorConfig.class::isInstance)
                    .map(CommandInjectorConfig.class::cast)
                    .forEach(c -> assertThat(c.faults()).containsKeys(FaultKind.CPU_SATURATE, FaultKind.MEM_PRESSURE));
        }
    }

    @Test
    @DisplayName("REQ-017: 존재하지 않는 설정 파일은 경로를 담아 실패한다")
    void missingFileFails() {
        Path missing = tmp.resolve("nope.yaml");
        assertThatThrownBy(() -> ConfigLoader.load(missing, Map.of(), ROOT))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining(missing.toString());
    }

    static Stream<Arguments> syntaxErrors() {
        return Stream.of(
                Arguments.of(VALID.replace("port: 8080", "prot: 8080"), "targets[0].prot"),
                Arguments.of(VALID.replace("    port: 8080\n", ""), "targets[0].port"),
                Arguments.of(VALID.replace("port: 8080", "port: null"), "targets[0].port"),
                Arguments.of(VALID.replace("kind: mysql", "kind: oracle"), "targets[0].db.kind"),
                Arguments.of(VALID.replace("type: toxiproxy", "type: chaosmesh"), "injectors.toxiproxy.type"));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("syntaxErrors")
    @DisplayName("REQ-018: 구문 오류는 YAML 경로를 담아 실패한다")
    void syntaxErrorsReportYamlPath(String yaml, String yamlPath) throws IOException {
        assertThat(fail(yaml).yamlPath()).isEqualTo(yamlPath);
    }

    static final String CMD_ALL_UNSUPPORTED = """
              cmd:
                type: command
                injectionPoint: HOST
                unit: "u"
                verifyMode: independent
                faults:
                  DOWN_REFUSE: unsupported
                  DOWN_BLACKHOLE: unsupported
                  LATENCY: unsupported
                  RESET: unsupported
                  BANDWIDTH: unsupported
                  CPU_SATURATE: unsupported
                  MEM_PRESSURE: unsupported
                  CALL_ERROR: unsupported
            """;

    /** 같은 이름의 대상을 하나 더 넣는 치환 문자열(이름 중복 오류용). */
    static final String DUPLICATE_TARGET = """
            targets:
              - name: petclinic
                image: x
                port: 1
                profile: p
                health: /h
                baseline: /b
                stimulus: /s
                db: { kind: mysql, schema: s }
              - name: petclinic""";

    /** kafkaChain 블록(payloadTemplate 치환 검증용). */
    static final String KAFKA_CHAIN_BLOCK = """
                dependencies: { kafka: true }
                kafkaChain: { topic: t, payloadTemplate: '{"id":"${chaos.uuid}","at":"${chaos.now}"}', resultPath: /r, jsonPath: n }
            """;

    static Stream<Arguments> semanticErrors() {
        return Stream.of(
                Arguments.of(VALID.replace("targets: [petclinic], injectors", "targets: [ghost], injectors"), "runs[0].targets[0]"),
                Arguments.of(VALID.replace("domains: [DB]", "domains: [REDIS]"), "runs[0].domains"),
                Arguments.of(VALID.replace("injectors: [toxiproxy]", "injectors: [nope]"), "runs[0].injectors[0]"),
                Arguments.of(VALID.replace("targets:\n  - name: petclinic", DUPLICATE_TARGET), "targets[1].name"),
                Arguments.of(VALID.replace("  toxiproxy: { type: toxiproxy }\n",
                        "  toxiproxy: { type: toxiproxy }\n" + CMD_ALL_UNSUPPORTED), "injectors.cmd.faults.TIMEOUT"),
                Arguments.of(VALID.replace("domains: [DB] }", "domains: [DB], wiring: { KAFKA: direct } }"), "runs[0].wiring.KAFKA"),
                Arguments.of(VALID.replace("version: 1", "version: 2"), "version"),
                Arguments.of(VALID.replace("    db: { kind",
                        "    source: { dir: ../x }\n    db: { kind"), "targets[0].source.build"),
                Arguments.of(VALID.replace("injectors: [toxiproxy], ", ""), "runs[0].injectors"),
                Arguments.of(VALID.replace("domains: [DB]", "domains: [INSTANCE]"), "runs[0].injectors"),
                Arguments.of(VALID.replace("domains: [DB] }", "domains: [DB], wiring: { DB: direct } }"), "runs[0].wiring.DB"));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("semanticErrors")
    @DisplayName("REQ-019: 의미 오류는 로드 시 YAML 경로를 담아 실패한다")
    void semanticErrorsReportYamlPath(String yaml, String yamlPath) throws IOException {
        assertThat(fail(yaml).yamlPath()).isEqualTo(yamlPath);
    }

    static final String DOCKER_PAUSE = """
              docker-pause:
                type: command
                injectionPoint: CONTAINER_RUNTIME
                unit: "컨테이너 전체 정지"
                verifyMode: independent
                faults:
                  DOWN_BLACKHOLE:
                    inject: [docker, pause, "${chaos.dep.container}"]
                    recover: [docker, unpause, "${chaos.dep.container}"]
                    verify: [docker, inspect, -f, "{{.State.Paused}}", "${chaos.dep.container}"]
                    verifyExpect: "true"
                  DOWN_REFUSE: unsupported
                  LATENCY: unsupported
                  RESET: unsupported
                  TIMEOUT: unsupported
                  BANDWIDTH: unsupported
                  CPU_SATURATE: unsupported
                  MEM_PRESSURE: unsupported
                  CALL_ERROR: unsupported
            """;

    private String withInjector(String block) {
        return VALID.replace("  toxiproxy: { type: toxiproxy }\n", "  toxiproxy: { type: toxiproxy }\n" + block);
    }

    @Test
    @DisplayName("REQ-066: command 주입기는 CALL_ERROR 를 명시해야 한다")
    void callErrorMustBeDeclared() throws IOException {
        assertThat(fail(withInjector(DOCKER_PAUSE.replace("      CALL_ERROR: unsupported\n", ""))).yamlPath())
                .isEqualTo("injectors.docker-pause.faults.CALL_ERROR");
        assertThat(load(withInjector(DOCKER_PAUSE)).injectors()).containsKey("docker-pause");
    }

    @Test
    @DisplayName("REQ-020: 치환 문법 — 리터럴 {{…}} 보존, 미정의/비허용 변수 오류, 이스케이프, env 기본값")
    void substitutionRules() throws IOException {
        HarnessConfig cfg = load(withInjector(DOCKER_PAUSE));
        var cmd = (CommandInjectorConfig) cfg.injectors().get("docker-pause");
        FaultCommandConfig bh = cmd.faults().get(FaultKind.DOWN_BLACKHOLE).orElseThrow();
        assertThat(bh.verify()).contains("{{.State.Paused}}");
        assertThat(cmd.faults().get(FaultKind.LATENCY)).isEmpty();
        assertThat(Substitution.chaosVars(bh.inject(), Map.of("dep.container", "abc")))
                .containsExactly("docker", "pause", "abc");

        assertThat(fail(withInjector(DOCKER_PAUSE.replace("[docker, pause, \"${chaos.dep.container}\"]",
                "[docker, pause, \"${chaos.foo}\"]"))).yamlPath())
                .isEqualTo("injectors.docker-pause.faults.DOWN_BLACKHOLE.inject[2]");
        assertThat(fail(withInjector(DOCKER_PAUSE.replace("[docker, pause, \"${chaos.dep.container}\"]",
                "[docker, pause, \"${env:X}\"]"))).getMessage()).contains("허용되지 않은");
        assertThat(fail(withInjector(DOCKER_PAUSE.replace("[docker, pause, \"${chaos.dep.container}\"]",
                "[docker, pause, \"${chaos.uuid}\"]"))).getMessage()).contains("chaos.uuid");

        HarnessConfig esc = load(withInjector(DOCKER_PAUSE.replace("[docker, pause, \"${chaos.dep.container}\"]",
                "[docker, pause, \"$${chaos.x}\", \"${chaos.dep.container}\"]")));
        FaultCommandConfig escBh = ((CommandInjectorConfig) esc.injectors().get("docker-pause"))
                .faults().get(FaultKind.DOWN_BLACKHOLE).orElseThrow();
        assertThat(Substitution.chaosVars(escBh.inject(), Map.of("dep.container", "c")))
                .containsExactly("docker", "pause", "${chaos.x}", "c");

        String withSource = VALID.replace("    db: { kind",
                "    source: { dir: \"${env:P:-../x}\", build: docker-build }\n    db: { kind");
        assertThat(load(withSource).target("petclinic").source().dir()).isEqualTo(ROOT.resolve("../x").normalize());
        assertThat(fail(VALID.replace("    db: { kind",
                "    source: { dir: \"${env:P}\", build: docker-build }\n    db: { kind")).yamlPath())
                .isEqualTo("targets[0].source.dir");
    }

    @Test
    @DisplayName("REQ-020: 치환을 허용하지 않는 필드(image·health·jarBuild 등)의 ${…} 는 문자 그대로 통과하지 않고 로드 오류, $${ 는 이스케이프")
    void substitutionInLiteralFieldsRejected() throws IOException {
        assertThat(fail(VALID.replace("image: chaos-petclinic:local", "image: \"chaos-${env:TAG}:local\"")).yamlPath())
                .isEqualTo("targets[0].image");
        assertThat(fail(VALID.replace("health: /actuator/health", "health: \"/${chaos.dep.host}/health\"")).yamlPath())
                .isEqualTo("targets[0].health");
        String jar = VALID.replace("    db: { kind",
                "    source: { dir: ../x, build: \"dockerfile:docker/petclinic/Dockerfile\", jarBuild: \"echo ${HOME}\", artifact: a.jar }\n    db: { kind");
        assertThat(fail(jar).yamlPath()).isEqualTo("targets[0].source.jarBuild");
        HarnessConfig esc = load(jar.replace("echo ${HOME}", "echo $${HOME}"));
        assertThat(esc.target("petclinic").source().jarBuild()).isEqualTo("echo ${HOME}");
    }

    @Test
    @DisplayName("defaults.probeTimeoutSeconds 는 생략하면 15(기존 고정값), 쓰면 그 값이다")
    void probeTimeoutDefault() throws IOException {
        assertThat(load(VALID).defaults().probeTimeoutSeconds()).isEqualTo(15);
        assertThat(load("defaults: { probeTimeoutSeconds: 7 }\n" + VALID).defaults().probeTimeoutSeconds()).isEqualTo(7);
    }

    @Test
    @DisplayName("defaults.probeTimeoutSeconds 가 1 미만이면 로드 오류")
    void probeTimeoutMustBePositive() {
        assertThatThrownBy(() -> load("defaults: { probeTimeoutSeconds: 0 }\n" + VALID))
                .isInstanceOf(ConfigException.class).hasMessageContaining("probeTimeoutSeconds");
        assertThatThrownBy(() -> load("defaults: { probeTimeoutSeconds: -3 }\n" + VALID))
                .isInstanceOf(ConfigException.class).hasMessageContaining("probeTimeoutSeconds");
    }

    @Test
    @DisplayName("REQ-020: payloadTemplate 의 ${chaos.uuid} 는 렌더링마다 새 값")
    void payloadTemplateUuid() throws IOException {
        HarnessConfig cfg = load(VALID.replace("    db: { kind", KAFKA_CHAIN_BLOCK + "    db: { kind"));
        KafkaChainConfig kc = cfg.target("petclinic").kafkaChain();
        String a = kc.renderPayload();
        String b = kc.renderPayload();
        assertThat(a).doesNotContain("${").isNotEqualTo(b);
    }

    @Test
    @DisplayName("REQ-020: 설정 주입기는 infraOnly self-test 를 돌므로 service.* 변수를 쓰면 로드 시 거부된다")
    void infraOnlyServiceVarRejected() throws IOException {
        ConfigException e = fail(withInjector(DOCKER_PAUSE.replace(
                "[docker, pause, \"${chaos.dep.container}\"]", "[docker, pause, \"${chaos.service.container}\"]")));
        assertThat(e.getMessage()).contains("service.container");
        // 2단계 개정(REQ-067): 경로는 argv 요소까지 가리킨다
        assertThat(e.yamlPath()).isEqualTo("injectors.docker-pause.faults.DOWN_BLACKHOLE.inject[2]");
    }

    @Test
    @DisplayName("REQ-018: 닫히지 않은 ${ 는 YAML 경로를 담은 ConfigException 이다")
    void unclosedTokenFails() throws IOException {
        assertThat(fail(withInjector(DOCKER_PAUSE.replace("[docker, pause, \"${chaos.dep.container}\"]",
                "[docker, pause, \"${chaos.dep.container\"]"))).yamlPath())
                .isEqualTo("injectors.docker-pause.faults.DOWN_BLACKHOLE.inject[2]");
    }

    @Test
    @DisplayName("REQ-020: 상대경로는 설정 파일 위치와 무관하게 하니스 루트 기준")
    void relativePathsResolveFromRepoRoot() {
        HarnessConfig pub = ConfigLoader.load(ROOT.resolve("config/ci-public.yaml"), Map.of(), ROOT);
        assertThat(pub.target("petclinic").source().dir()).isEqualTo(ROOT.resolve("../spring-petclinic").normalize());
    }

    @Test
    @DisplayName("공백·한글이 든 경로도 그대로 해석된다")
    void pathWithSpacesResolves() throws IOException {
        String yaml = VALID.replace("    db: { kind",
                "    source: { dir: \"${env:D}\", build: docker-build }\n    db: { kind");
        HarnessConfig cfg = ConfigLoader.load(write(yaml), Map.of("D", "/tmp/내 드라이브/x"), ROOT);
        assertThat(cfg.target("petclinic").source().dir()).isEqualTo(Path.of("/tmp/내 드라이브/x"));
    }

    @Test
    @DisplayName("REQ-018: 중복 맵 키는 오류다")
    void duplicateKeyFails() throws IOException {
        assertThat(fail(VALID.replace("    port: 8080\n", "    port: 8080\n    port: 8081\n")).getMessage())
                .contains("Duplicate");
    }

    @Test
    @DisplayName("빈 파일·매핑이 아닌 YAML 은 파일 경로를 담아 실패한다")
    void emptyOrNonMappingFileFails() throws IOException {
        fail("");
        fail("- a\n- b\n");
    }

    // ------------------------------------------------------------ 2단계(REQ-065~075)

    /** 서비스 변수를 쓰는 command 주입기(설계 6.3 형식). __SELF__ 자리에 selfTest 줄을 넣는다. */
    static final String SVC_CMD = """
              svc:
                type: command
                injectionPoint: IN_PROCESS
                unit: "메서드 호출"
                verifyMode: self-reported
            __SELF__
                faults:
                  LATENCY:
                    inject: [scripts/injectors/x.sh, latency, "${chaos.service.container}", "${chaos.service.port}", "${chaos.fault.ms}"]
                    recover: [scripts/injectors/x.sh, recover, "${chaos.service.container}"]
                    verify: [scripts/injectors/x.sh, status, "${chaos.service.container}"]
                    verifyExpect: active
                    verifyCleanExpect: clean
                  DOWN_REFUSE: unsupported
                  DOWN_BLACKHOLE: unsupported
                  RESET: unsupported
                  TIMEOUT: unsupported
                  BANDWIDTH: unsupported
                  CPU_SATURATE: unsupported
                  MEM_PRESSURE: unsupported
                  CALL_ERROR: unsupported
            """;

    private String svc(String selfLines) {
        return withInjector(SVC_CMD.replace("__SELF__\n", selfLines));
    }

    @Test
    @DisplayName("REQ-065: command 주입기는 injectionPoint·unit·verifyMode 가 필수이고 허용값만 받는다")
    void commandInjectorRequiresPointUnitVerifyMode() throws IOException {
        HarnessConfig ok = load(withInjector(DOCKER_PAUSE));
        var c = (CommandInjectorConfig) ok.injectors().get("docker-pause");
        assertThat(c.injectionPoint()).isEqualTo(com.chaos.injector.InjectionPoint.CONTAINER_RUNTIME);
        assertThat(c.unit()).isEqualTo("컨테이너 전체 정지");
        assertThat(c.verifyMode()).isEqualTo(com.chaos.injector.VerifyMode.INDEPENDENT);
        for (String f : List.of("injectionPoint", "unit", "verifyMode")) {
            String broken = DOCKER_PAUSE.lines().filter(l -> !l.trim().startsWith(f + ":"))
                    .reduce("", (a, b) -> a + b + "\n");
            assertThat(fail(withInjector(broken)).yamlPath()).isEqualTo("injectors.docker-pause." + f);
        }
        ConfigException bad = fail(withInjector(DOCKER_PAUSE.replace("CONTAINER_RUNTIME", "FOO")));
        assertThat(bad.yamlPath()).isEqualTo("injectors.docker-pause.injectionPoint");
        assertThat(bad.getMessage()).contains("NETWORK_PROXY");
        ConfigException badMode = fail(withInjector(DOCKER_PAUSE.replace("verifyMode: independent", "verifyMode: maybe")));
        assertThat(badMode.getMessage()).contains("self-reported");
    }

    @Test
    @DisplayName("REQ-067: selfTest 가 infra(기본)면 서비스 변수를 쓸 수 없고 service 면 쓸 수 있다")
    void serviceVarsOnlyForServiceSelfTest() throws IOException {
        assertThat(fail(svc("")).yamlPath()).startsWith("injectors.svc.faults.LATENCY.inject");
        HarnessConfig cfg = load(svc("    selfTest: service\n"));
        var c = (CommandInjectorConfig) cfg.injectors().get("svc");
        assertThat(c.selfTest()).isEqualTo(SelfTestMode.SERVICE);
        assertThat(c.faults().get(FaultKind.LATENCY).orElseThrow().verifyCleanExpect()).isEqualTo("clean");
        assertThat(fail(svc("    selfTest: other\n")).yamlPath()).isEqualTo("injectors.svc.selfTest");
    }

    @Test
    @DisplayName("REQ-068: imageVariant 는 실행 단위 대상이 그 변형을 선언해야 한다")
    void imageVariantMustExist() throws IOException {
        String yaml = svc("    selfTest: service\n    service: { imageVariant: cm4sb }\n")
                .replace("[petclinic], injectors: [toxiproxy]", "[petclinic], injectors: [svc]");
        ConfigException e = fail(yaml);
        assertThat(e.yamlPath()).isEqualTo("runs[0]");
        assertThat(e.getMessage()).contains("svc").contains("cm4sb");
        HarnessConfig ok = load(yaml.replace("    db: { kind: mysql, schema: petclinic, lockTable: owners }\n",
                "    db: { kind: mysql, schema: petclinic, lockTable: owners }\n    variants: { cm4sb: { dockerfile: docker/x/Dockerfile } }\n"));
        assertThat(ok.target("petclinic").variants()).containsKey("cm4sb");
    }

    @Test
    @DisplayName("REQ-068: selfTestTarget 은 존재하고 변형을 선언해야 하며, 없으면 첫 public 대상이 필요하다")
    void selfTestTargetMustExist() throws IOException {
        String priv = svc("    selfTest: service\n").replace("    db: { kind: mysql", "    visibility: private\n    db: { kind: mysql");
        assertThat(fail(priv).yamlPath()).isEqualTo("injectors.svc.selfTestTarget");
        assertThat(load(priv.replace("    selfTest: service\n", "    selfTest: service\n    selfTestTarget: petclinic\n"))
                .injectors()).containsKey("svc");
        assertThat(fail(svc("    selfTest: service\n    selfTestTarget: nope\n")).yamlPath())
                .isEqualTo("injectors.svc.selfTestTarget");
        assertThat(fail(svc("    selfTest: service\n    service: { imageVariant: cm4sb }\n")).yamlPath())
                .isEqualTo("injectors.svc.selfTestTarget");
    }

    @Test
    @DisplayName("REQ-069: service.env 는 ${chaos.target.profile} 만 치환 변수로 받는다")
    void serviceEnvRejectsArgvVars() throws IOException {
        HarnessConfig ok = load(svc("    selfTest: service\n    service: { env: { P: \"${chaos.target.profile},x\" } }\n"));
        assertThat(((CommandInjectorConfig) ok.injectors().get("svc")).service().env())
                .containsEntry("P", "${chaos.target.profile},x");
        assertThat(fail(svc("    selfTest: service\n    service: { env: { P: \"${chaos.dep.port}\" } }\n")).yamlPath())
                .isEqualTo("injectors.svc.service.env.P");
    }

    @Test
    @DisplayName("REQ-071: 훅 scope 별 허용 변수 — stack 범위는 dep.* 를 쓸 수 없다")
    void hookScopeVars() throws IOException {
        String stackDep = "    selfTest: service\n    prepare: { scope: stack, argv: [x, \"${chaos.dep.port}\"] }\n";
        assertThat(fail(svc(stackDep)).yamlPath()).isEqualTo("injectors.svc.prepare.argv[1]");
        HarnessConfig ok = load(svc("    selfTest: service\n    hookTimeoutSeconds: 30\n"
                + "    prepare: { scope: dependency, argv: [x, \"${chaos.dep.port}\"] }\n"
                + "    cleanup: { scope: stack, argv: [y, \"${chaos.stack.id}\"] }\n"));
        var c = (CommandInjectorConfig) ok.injectors().get("svc");
        assertThat(c.prepare().scope()).isEqualTo(HookConfig.Scope.DEPENDENCY);
        assertThat(c.cleanup().argv()).containsExactly("y", "${chaos.stack.id}");
        assertThat(c.hookTimeoutSeconds()).isEqualTo(30);
        assertThat(((CommandInjectorConfig) load(withInjector(DOCKER_PAUSE)).injectors().get("docker-pause"))
                .hookTimeoutSeconds()).isEqualTo(120);
    }

    static final String COMPARE_REPORT = "report: { cellStore: docs/reports/compare-cells.json, gapReport: false, keepJournals: true }\n";

    @Test
    @DisplayName("REQ-074: repeat 는 1~5, 단위 시나리오 키만 허용한다")
    void repeatValidation() throws IOException {
        String base = COMPARE_REPORT + VALID.replace("domains: [DB] }", "domains: [DB], scenarios: [S2], repeat: { S2: 3 } }");
        assertThat(load(base).runs().get(0).repeat()).containsEntry(com.chaos.plan.ScenarioId.S2, 3);
        assertThat(fail(base.replace("S2: 3", "S2: 0")).yamlPath()).isEqualTo("runs[0].repeat.S2");
        assertThat(fail(base.replace("S2: 3", "S2: 6")).yamlPath()).isEqualTo("runs[0].repeat.S2");
        assertThat(fail(base.replace("repeat: { S2: 3 }", "repeat: { S6: 2 }")).yamlPath()).isEqualTo("runs[0].repeat.S6");
    }

    @Test
    @DisplayName("REQ-074: gap 저장소 설정에서는 repeat >1 을 거부한다")
    void repeatRequiresCompareStore() throws IOException {
        String noReport = VALID.replace("domains: [DB] }", "domains: [DB], scenarios: [S2], repeat: { S2: 3 } }");
        assertThat(fail(noReport).yamlPath()).isEqualTo("runs[0].repeat.S2");
    }

    @Test
    @DisplayName("REQ-075: report 생략 시 gap 저장소 기본값, 비교 값 바인딩, 알 수 없는 키 거부")
    void reportDefaultsAndCompare() throws IOException {
        assertThat(load(VALID).report()).isEqualTo(ReportConfig.DEFAULT);
        ReportConfig r = load(COMPARE_REPORT + VALID).report();
        assertThat(r.cellStore()).isEqualTo("docs/reports/compare-cells.json");
        assertThat(r.gapReport()).isFalse();
        assertThat(r.keepJournals()).isTrue();
        assertThat(r.isCompare()).isTrue();
        assertThat(fail("report: { foo: 1 }\n" + VALID).yamlPath()).isEqualTo("report.foo");
    }

    @Test
    @DisplayName("REQ-065: command 주입기는 선택 필드 tool·toolVersion 을 받는다(비교 매트릭스 표 1)")
    void toolAndVersionOptional() throws IOException {
        var c = (CommandInjectorConfig) load(withInjector(DOCKER_PAUSE.replace("verifyMode: independent",
                "verifyMode: independent\n    tool: \"docker CLI\"\n    toolVersion: \"29\""))).injectors().get("docker-pause");
        assertThat(c.tool()).isEqualTo("docker CLI");
        assertThat(c.toolVersion()).isEqualTo("29");
        assertThat(((CommandInjectorConfig) load(withInjector(DOCKER_PAUSE)).injectors().get("docker-pause")).tool()).isNull();
    }

    /** SERVICE 대상 자원 주입기 픽스처(selfTest: resource). __EXTRA__ 자리에 훅 등을 넣는다. */
    static final String RES_CMD = """
              res:
                type: command
                injectionPoint: CONTAINER_RUNTIME
                unit: "프로세스"
                verifyMode: independent
                selfTest: resource
            __EXTRA__
                faults:
                  CPU_SATURATE:
                    inject: [scripts/injectors/x.sh, inject, "${chaos.service.container}", cpu, "${chaos.fault.workers}"]
                    recover: [scripts/injectors/x.sh, recover, "${chaos.service.container}"]
                    verify: [scripts/injectors/observe-load.sh, cpu, "${chaos.service.container}", expect-active, "80"]
                    verifyExpect: active
                    verifyCleanCommand: [scripts/injectors/observe-load.sh, cpu, "${chaos.service.container}", expect-clean, "80"]
                    verifyCleanExpect: clean
                    timeoutSeconds: 60
                  MEM_PRESSURE:
                    inject: [x, "${chaos.fault.bytes}", "${chaos.fault.pct}", "${chaos.db.kind}"]
                    recover: [x]
                    verify: [x, "${chaos.fault.activeMb}"]
                    verifyExpect: active
                    verifyCleanCommand: [x, "${chaos.fault.cleanMb}"]
                    verifyCleanExpect: clean
                    timeoutSeconds: 60
                  DOWN_REFUSE: unsupported
                  DOWN_BLACKHOLE: unsupported
                  LATENCY: unsupported
                  RESET: unsupported
                  TIMEOUT: unsupported
                  BANDWIDTH: unsupported
                  CALL_ERROR: unsupported
            """;

    private String res(String extra) {
        return withInjector(RES_CMD.replace("__EXTRA__\n", extra));
    }

    @Test
    @DisplayName("REQ-110: 장애 argv 의 ${chaos.fault.workers|bytes|pct|activeMb|cleanMb}·${chaos.db.kind} 는 로드되고 params·DbKind 로 치환된다")
    void resourceFaultVarsSubstituted() throws IOException {
        HarnessConfig cfg = load(res(""));
        var c = (CommandInjectorConfig) cfg.injectors().get("res");
        FaultCommandConfig mem = c.faults().get(FaultKind.MEM_PRESSURE).orElseThrow();
        Map<String, String> vars = Map.of("fault.bytes", "335544320", "fault.pct", "85", "fault.activeMb", "683",
                "fault.cleanMb", "587", "db.kind", "mysql");
        assertThat(Substitution.chaosVars(mem.inject(), vars)).containsExactly("x", "335544320", "85", "mysql");
        assertThat(Substitution.chaosVars(mem.verifyCleanCommand(), vars)).containsExactly("x", "587");
        assertThat(c.faults().get(FaultKind.CPU_SATURATE).orElseThrow().inject()).contains("${chaos.fault.workers}");
    }

    @Test
    @DisplayName("REQ-110: stack 범위 훅 argv 의 ${chaos.fault.bytes} 는 ConfigException, ${chaos.db.kind} 는 허용된다")
    void resourceVarScopeInHooks() throws IOException {
        assertThat(fail(res("    prepare: { scope: stack, argv: [x, \"${chaos.fault.bytes}\"] }\n")).yamlPath())
                .isEqualTo("injectors.res.prepare.argv[1]");
        HarnessConfig ok = load(res("    prepare: { scope: stack, argv: [x, \"${chaos.db.kind}\", \"${chaos.service.container}\"] }\n"));
        assertThat(((CommandInjectorConfig) ok.injectors().get("res")).prepare().argv()).contains("${chaos.db.kind}");
    }

    @Test
    @DisplayName("REQ-112: 자원 장애 종류(CPU_SATURATE·MEM_PRESSURE)를 선언하지 않은 command 주입기는 ConfigException")
    void resourceKindsMustBeDeclared() throws IOException {
        assertThat(fail(withInjector(DOCKER_PAUSE.replace("      CPU_SATURATE: unsupported\n", ""))).yamlPath())
                .isEqualTo("injectors.docker-pause.faults.CPU_SATURATE");
        assertThat(fail(withInjector(DOCKER_PAUSE.replace("      MEM_PRESSURE: unsupported\n", ""))).yamlPath())
                .isEqualTo("injectors.docker-pause.faults.MEM_PRESSURE");
    }

    @Test
    @DisplayName("REQ-112: verifyCleanCommand argv 도 infra 주입기 서비스 변수 검사 대상이다")
    void verifyCleanCommandInfraServiceVarRejected() throws IOException {
        String infra = DOCKER_PAUSE.replace("        verifyExpect: \"true\"\n", """
                        verifyExpect: "true"
                        verifyCleanCommand: [x, "${chaos.service.container}"]
                        verifyCleanExpect: "false"
                """);
        assertThat(infra).contains("verifyCleanCommand");
        assertThat(fail(withInjector(infra)).yamlPath())
                .isEqualTo("injectors.docker-pause.faults.DOWN_BLACKHOLE.verifyCleanCommand[1]");
    }

    @Test
    @DisplayName("REQ-113: runs 의 wiring 에 SERVICE 키가 있으면 ConfigException")
    void serviceWiringRejected() throws IOException {
        String yaml = res("").replace("injectors: [toxiproxy], domains: [DB] }",
                "injectors: [res], domains: [SERVICE], wiring: { SERVICE: direct } }");
        assertThat(fail(yaml).yamlPath()).isEqualTo("runs[0].wiring.SERVICE");
    }

    @Test
    @DisplayName("REQ-126: verifyCleanCommand 는 argv 로 읽히고, verifyCleanExpect 없이 쓰면 ConfigException")
    void verifyCleanCommandNeedsExpect() throws IOException {
        var c = (CommandInjectorConfig) load(res("")).injectors().get("res");
        assertThat(c.faults().get(FaultKind.CPU_SATURATE).orElseThrow().verifyCleanCommand())
                .containsExactly("scripts/injectors/observe-load.sh", "cpu", "${chaos.service.container}", "expect-clean", "80");
        String noExpect = res("").replaceFirst("        verifyCleanExpect: clean\n", "");
        assertThat(fail(noExpect).yamlPath()).isEqualTo("injectors.res.faults.CPU_SATURATE.verifyCleanExpect");
        assertThat(((CommandInjectorConfig) load(withInjector(DOCKER_PAUSE)).injectors().get("docker-pause"))
                .faults().get(FaultKind.DOWN_BLACKHOLE).orElseThrow().verifyCleanCommand()).isNull();
    }

    @Test
    @DisplayName("REQ-134: selfTest: resource 는 RESOURCE 모드로 읽히고 서비스 변수를 쓸 수 있다")
    void resourceSelfTestMode() throws IOException {
        assertThat(((CommandInjectorConfig) load(res("")).injectors().get("res")).selfTest())
                .isEqualTo(SelfTestMode.RESOURCE);
    }

    @Test
    @DisplayName("REQ-132: SERVICE 주입기 설정은 verifyMode independent, 장애 종류별 timeoutSeconds 60 으로 읽힌다")
    void resourceInjectorTimeoutAndMode() throws IOException {
        var c = (CommandInjectorConfig) load(res("")).injectors().get("res");
        assertThat(c.verifyMode()).isEqualTo(com.chaos.injector.VerifyMode.INDEPENDENT);
        assertThat(c.faults().get(FaultKind.CPU_SATURATE).orElseThrow().timeoutSeconds()).isEqualTo(60);
        assertThat(c.faults().get(FaultKind.MEM_PRESSURE).orElseThrow().timeoutSeconds()).isEqualTo(60);
    }

    @Test
    @DisplayName("REQ-136: compare-petclinic 의 chaosblade-jvm 장애 argv 는 ${chaos.db.kind} 를 넘긴다")
    void chaosbladeJvmPassesDbKind() {
        HarnessConfig cmp = ConfigLoader.load(ROOT.resolve("config/compare-petclinic.yaml"), Map.of(), ROOT);
        var c = (CommandInjectorConfig) cmp.injectors().get("chaosblade-jvm");
        for (FaultKind k : List.of(FaultKind.LATENCY, FaultKind.CALL_ERROR)) {
            assertThat(c.faults().get(k).orElseThrow().inject()).as(k.name()).endsWith("${chaos.db.kind}");
        }
    }
}
