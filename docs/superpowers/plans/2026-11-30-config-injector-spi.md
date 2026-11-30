# spring-chaos-harness 1단계 구현 계획: 설정 파일 + 주입기 SPI + 운영 정비

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 대상 정의를 YAML로 옮기고, 장애 주입을 교체 가능한 SPI(Toxiproxy + command)로 바꾸며, 리포트를 주입기 차원·명시 verdict·출처 메타·기준선 비교로 확장하고, 공개 대상만으로 CI 게이트를 돌린다.

**Architecture:** 하니스는 테스트 전용 Gradle 프로젝트다(`src/test/java`만 존재). 새 코드도 모두 `src/test/java/com/chaos/**`에 둔다. Gradle 보조 태스크(`validateChaosConfig`, `buildImages`, `renderReport`, `verifyReport`, `migrateBaseline`)는 테스트 런타임 클래스패스의 `main` 클래스를 `JavaExec`로 실행한다. 판정식은 `ScenarioJudge`(순수 함수)에 모으고, 실행 순서·원복 규칙은 `ScenarioRunner`가 `ScenarioEnv` 인터페이스 위에서 처리한다. 그래서 가짜 환경으로 단위 테스트할 수 있다.

**Tech Stack:** JDK 21, Gradle(wrapper), JUnit 5.11.4, Testcontainers 1.21.3, toxiproxy-java 2.1.7, Jackson YAML(`jackson-dataformat-yaml`, `jackson-bom`으로 wiremock 3.9.2의 databind와 정렬), AssertJ, Awaitility, GitHub Actions.

**Spec:** [설계](../specs/2026-11-30-config-and-injector-spi-design.md)(개정 3), [요구사항명세](../requirements/2026-11-30-config-injector-requirements.md)(REQ-017~063, REQ-064 🔵 연기)

## Global Constraints
- 대상 서비스 레포(tainted 5개, spring-petclinic)는 수정하지 않는다. 결함 수정은 이 도구의 일이 아니다.
- 상대경로의 기준은 하니스 레포 루트다(설정 파일 위치 무관).
- 치환 문법: `${env:NAME[:-default]}`(허용 필드: `source.dir`, `env.*`), `${chaos.<var>}`(허용 필드: command argv와 `kafkaChain.payloadTemplate`), `$${`(이스케이프). 그 밖의 중괄호는 문자 그대로 둔다.
- `${chaos.*}` argv 허용 변수: `dep.container`, `dep.host`, `dep.port`, `service.container`, `fault.ms`, `fault.kbps`, `run.id`. `uuid`·`now`는 `payloadTemplate` 전용이다.
- 셀 키: `injector|wiring|domain|service|scenarioId`. SPI 밖 셀의 injector/wiring 고정값: S6은 `jdbc-side`/`direct`, I1~I4는 `docker-api`/`n/a`.
- Verdict: `PASS`, `RED`, `NS`, `NA`, `INVALID`. 렌더링 표기는 `pass`/`red`/`N/S`/`N/A`/`INVALID`.
- FaultKind: `DOWN_REFUSE`, `DOWN_BLACKHOLE`, `LATENCY`, `RESET`, `TIMEOUT`, `BANDWIDTH`.
- Toxiproxy 이미지 기본값: `ghcr.io/shopify/toxiproxy:2.11.0`. DB 이미지: `postgres:18.1`, `mysql:8.0`.
- 프로브 JDBC 타임아웃: MySQL `connectTimeout=3000&socketTimeout=3000`, PG `connectTimeout=3&socketTimeout=3`.
- self-test: 주입~원복 확인 구간에 `assertTimeoutPreemptively(30s)`, 원복 확인 대기 상한 10초.
- Gradle 속성: `-Pchaos.config`(기본 `chaos-harness.yaml`), `-Pchaos.targets`, `-Pchaos.strictImages`, 기존 `-Ptags`.
- 게이트 태그: `HarnessSelfTest`, `Precondition`, `Unit`. 리포트 태그: `ChaosScenario`.
- 자동 수용 테스트는 `@DisplayName("REQ-xxx: …")`로 REQ-ID를 참조한다.
- 테스트가 만드는 컨테이너·네트워크·이미지에는 `test-run=<RUN_ID>` 라벨을 붙인다. `RUN_ID`는 `build/chaos/run-ids.txt`에 덧붙인다.
- 기준선: `docs/resilience-gap-report.md` @ `f2e996b`, 74셀, red 12.
- 문서 산문은 한국어로 쓰고, 코드·식별자·커밋 메시지는 영어로 쓴다.

## Review Focus
1. **리포트 저장 중 중단**(Ctrl-C, OOM)으로 `docs/reports/gap-cells.json`이 반쯤 쓰인 상태가 되면 다음 실행이 깨진다. 저장은 임시 파일 → `ATOMIC_MOVE`로 한다. Task 3의 `CellStoreTest#saveIsAtomic`이 고정한다.
2. **근거 문자열에 `|`나 개행**이 있으면 Markdown 표가 깨진다. 렌더러가 `|`를 `/`로, 개행을 공백으로 바꾼다. Task 3의 `GapReportTest#evidenceEscaped`가 고정한다.
3. **경로에 공백·한글**(예: Google Drive 마운트 `내 드라이브`)이 있으면 문제가 될 수 있다. argv 배열로 실행하므로 문제가 없어야 한다. Task 1의 `HarnessConfigTest#pathWithSpacesResolves`가 고정한다.
4. **command inject 명령이 non-zero로 끝났는데 일부 효과가 남은 경우**(예: pause는 됐는데 출력 파싱 실패)가 있다. recover를 best-effort로 1회 실행한 뒤 예외를 낸다. Task 6의 `CommandInjectorTest#injectFailureRunsRecover`가 고정한다.
5. **빈 YAML 파일이나 루트가 리스트인 YAML**은 NPE가 아니라 "설정 파일이 비었거나 형식이 다름 + 경로"로 실패해야 한다. Task 1의 `HarnessConfigTest#emptyOrNonMappingFileFails`가 고정한다.

---

## 파일 구조
```
build.gradle                                   (수정: 의존성, 태스크, 태그)
chaos-harness.yaml                             (신규: 루트 설정 6대상)
config/ci-public.yaml                          (신규: 공개 설정)
scripts/build-images.sh                        (수정: buildImages 래퍼)
scripts/verify-build-contracts.sh              (신규)
.github/workflows/gate.yml                     (신규) / sonar.yml (수정: JDK 21)
src/test/java/com/chaos/
  config/  HarnessConfig, TargetConfig, SourceConfig, DbConfig, RedisConfig, KafkaChainConfig,
           InjectorConfig, FaultCommandConfig, RunConfig, ConfigLoader, ConfigException,
           Substitution, ConfigCli(main)
  plan/    ScenarioId, Domain, RunUnit, PlannedCell, RunPlanner
  injector/ FaultInjector, FaultHandle, Verification, FaultKind, FaultSpec, InjectionPoint,
           StackSpec, StackContext, UnsupportedFaultException, RestoreFailedException,
           CommandTimeoutException, ToxiproxyInjector, CommandInjector, Injectors(factory)
  scenario/ ScenarioEnv, StackScenarioEnv, ScenarioJudge, ScenarioRunner, DependencyScenarios(삭제)
  report/  Verdict, Cell, CellStore, ReportRenderer, ChangeClassifier, BaselineMigrator(main),
           RunContext, Journal, JournalSummary, ReportVerifier, VerifyReportCli(main), RenderReportCli(main)
  image/   ImageBuilder, BuildImagesCli(main), ImageFreshness
  support/ ChaosStack(수정), StackWiring(신규), Dependency(수정: 포트 제거), DbKind, HttpProbe(유지),
           SqlFaults·PgSqlFaults·MySqlFaults(유지), InstanceFaults(유지), Unit(신규 태그),
           Faults·Targets·ChaosTarget·GapReport(삭제)
  (테스트) config/HarnessConfigTest, plan/RunPlannerTest, scenario/ScenarioJudgeTest,
           scenario/ScenarioRunnerTest, injector/CommandInjectorTest, report/GapReportTest,
           report/CellStoreTest, report/BaselineMigrationTest, report/JournalTest,
           report/ReportVerifierTest, image/ImageFreshnessTest, docs/DocDriftTest,
           selftest/HarnessSelfTest(재작성), selftest/SqlFaultsSelfTest(수정),
           selftest/InjectorExtensionSelfTest(신규), gate/LeakGateTest·BuildTaskTest(수정),
           ServicePreconditionTest(수정), Db/Kafka/Redis/KafkaChain/InstanceFaultScenarioTest(수정)
src/test/resources/config-fixtures/*.yaml, report-fixtures/*  (신규 픽스처)
docs/reports/2026-08-10-baseline.md, baseline-2026-08-10.json, gap-cells.json (신규)
```

---

### Task 1: 설정 모델·로더·검증·치환 + `validateChaosConfig`
**REQ-IDs:** REQ-017, REQ-018, REQ-019, REQ-020, REQ-021(태스크 의존), REQ-058(신뢰 경계 문구는 Task 14)

**Files:**
- Create: `src/test/java/com/chaos/config/*.java`, `src/test/java/com/chaos/support/Unit.java`, `chaos-harness.yaml`, `config/ci-public.yaml`, `src/test/resources/config-fixtures/*.yaml`
- Modify: `build.gradle`
- Test: `src/test/java/com/chaos/config/HarnessConfigTest.java`

**Interfaces:**
- Produces:
  - `record HarnessConfig(int version, StackConfig stack, Defaults defaults, List<TargetConfig> targets, Map<String, InjectorConfig> injectors, List<RunConfig> runs, Path file)`
    - `TargetConfig target(String name)`
    - `List<TargetConfig> publicTargets()`
  - `record TargetConfig(String name, String image, int port, String profile, String health, String baseline, String stimulus, DbConfig db, Map<String,String> env, Dependencies dependencies, KafkaChainConfig kafkaChain /*nullable*/, SourceConfig source /*nullable*/, Visibility visibility)`
    - `boolean hasDomain(Domain d)`
  - `record DbConfig(DbKind kind, String schema, String lockTable /*nullable*/)`
  - `record Dependencies(boolean kafka, RedisConfig redis /*nullable*/)`
  - `record RedisConfig(String hostEnv, String portEnv)`
  - `record KafkaChainConfig(String topic, String payloadTemplate, String resultPath, String jsonPath)`
    - `String renderPayload()`: 호출마다 `${chaos.uuid}`는 새 UUID로, `${chaos.now}`는 ISO-8601 시각으로 치환
  - `record SourceConfig(Path dir, String ref, String build, String jarBuild, String artifact)`: `dir`는 이미 해석된 절대경로
  - `sealed InjectorConfig permits ToxiproxyInjectorConfig, CommandInjectorConfig`
    - `CommandInjectorConfig(Map<FaultKind, Optional<FaultCommandConfig>> faults)`: `Optional.empty()` = unsupported
  - `record FaultCommandConfig(List<String> inject, List<String> recover, List<String> verify, String verifyExpect, int timeoutSeconds /*default 30*/)`
  - `record RunConfig(List<String> targets, List<String> injectors /*nullable*/, Set<Domain> domains, List<ScenarioId> scenarios /*nullable*/, Map<Domain, Wiring> wiring)`
  - `enum Wiring { PROXIED, DIRECT, NA }`
  - `enum Visibility { PUBLIC, PRIVATE }`
  - `enum Domain { DB, KAFKA, REDIS, INSTANCE }`
  - `ConfigLoader.load(Path file, Map<String,String> env) -> HarnessConfig`: 실패 시 `ConfigException`
  - `ConfigLoader.resolveDefault() -> Path`: 시스템 속성 `chaos.config` 또는 `chaos-harness.yaml`. 레포 루트는 시스템 속성 `chaos.root`, 없으면 user.dir
  - `ConfigException(Path file, String yamlPath, String message)`: `getMessage()`에 세 값이 모두 들어간다
  - `Substitution.chaosVars(List<String> argv, Map<String,String> vars) -> List<String>`
  - `ConfigCli.main(String[])`: 로드에 실패하면 메시지를 출력하고 `System.exit(2)`, 성공하면 대상·runs 요약 출력
  - `@Unit` 태그 애노테이션(`@Tag("Unit")`)
- Consumes: `ScenarioId`는 Task 2에서 정의한다. 이 태스크에서 먼저 enum만 만든다(값 `S1,S1b,S2,S3,S4,S5,S6,K1,K2,I1,I2,I3,I4`, `id()`는 `"S1b"` 같은 표기). `DbKind`는 기존 것을 쓴다.

- [ ] **Step 1: 실패 테스트 작성** — `HarnessConfigTest`(`@Unit`). 각 메서드의 `@DisplayName`에 REQ-ID를 넣는다.
  - `loadsOnlyConfiguredTargets`(REQ-017): `config-fixtures/one-target.yaml` → `targets()`의 이름이 `[petclinic]`
  - `rootAndPublicConfigsLoad`(REQ-017): 실제 `chaos-harness.yaml`의 대상 6개, `config/ci-public.yaml`의 대상 `[petclinic]`과 injectors `{toxiproxy, docker-pause}`
  - `missingFileFails`(REQ-017): 메시지에 경로 포함
  - `syntaxErrorsReportYamlPath`(REQ-018), 파라미터화 4건:
    - unknown key `targets[0].prot` → yamlPath `targets[0].prot`
    - missing `targets[0].port`
    - null primitive
    - `db.kind: oracle`
    - 각각 `ConfigException.file()`과 `yamlPath()`를 단언
  - `semanticErrorsReportYamlPath`(REQ-019): runs에 미정의 대상, petclinic × REDIS, 이름 중복, command FaultKind 누락(`TIMEOUT` 미기재), KAFKA direct, `version: 2`, source.dir 있고 build 없음, DB runs에 injectors 없음, INSTANCE-only runs에 injectors 지정. 각각 yamlPath를 단언한다.
  - `substitutionRules`(REQ-020):
    - docker-pause 예시를 로드하면 argv에 `{{.State.Paused}}`가 그대로 남음
    - `${chaos.foo}`는 오류
    - argv의 `${env:X}`는 오류
    - `$${chaos.x}` → `${chaos.x}`
    - `${env:P:-../x}`(env 없음)는 루트 기준 `../x`로 해석
    - `${env:P}`(env 없고 기본값 없음)는 오류
    - argv의 `${chaos.uuid}`는 오류
    - `renderPayload()` 2회 호출하면 서로 다른 UUID
  - `infraOnlyServiceVarRejected`(REQ-020): self-test 대상 주입기가 `${chaos.service.container}`를 쓰면 오류. 이 검증은 `ConfigLoader.validateForInfraOnly(InjectorConfig)`로 노출한다.
  - `relativePathsResolveFromRepoRoot`: `config/ci-public.yaml`의 `../spring-petclinic` → `<root>/../spring-petclinic`
  - `pathWithSpacesResolves`(Review Focus 3): `${env:D}`에 `"/tmp/내 드라이브/x"` → `SourceConfig.dir()`가 그 경로와 같음
  - `emptyOrNonMappingFileFails`(Review Focus 5): 빈 파일, 루트가 리스트인 파일 → `ConfigException`이고 메시지에 파일 경로 포함
- [ ] **Step 2: 실행해 실패 확인**: `./gradlew test --tests 'com.chaos.config.HarnessConfigTest'` → 컴파일 실패
- [ ] **Step 3: 구현**
  - `build.gradle`에 `testImplementation platform('com.fasterxml.jackson:jackson-bom:2.17.2')`와 `testImplementation 'com.fasterxml.jackson.dataformat:jackson-dataformat-yaml'`을 추가한다. 정렬할 버전은 `./gradlew dependencies --configuration testRuntimeClasspath | grep jackson-databind`로 wiremock이 끄는 버전을 먼저 확인하고 그 버전으로 맞춘다.
  - 파싱 방식: Jackson `YAMLMapper`로 `JsonNode`를 읽고, YAML 경로를 추적하는 수동 바인더로 record를 만든다. 알 수 없는 키·필수 누락·null·enum 오류를 경로와 함께 보고하기 위해서다. `unsupported` 문자열과 객체가 섞이는 다형 값도 이 바인더가 처리한다.
  - 의미 검증은 바인딩 이후 별도 패스에서 한다.
  - 루트 `chaos-harness.yaml`에는 기존 `Targets.java`의 6개 값을 그대로 옮긴다:
    - `dbEndpoint` → `stimulus`
    - `baselineReadPath` → `baseline`
    - `needsDiaryStub` → `env: {SERVICES_DIARY_URL: http://localhost:1}`
    - analytics에 `kafkaChain: {topic: diary.created, payloadTemplate: '{"eventId":"${chaos.uuid}","userId":"chaos-user","diaryId":"${chaos.uuid}","primaryEmotion":"JOY","energyScore":7,"occurredAt":"${chaos.now}"}', resultPath: /internal/analytics/global, jsonPath: totalPoints}`
    - runs는 설계 5.2 + 5.14-1 그대로
    - `source.dir`는 `../tainted-spring-<name>`. petclinic은 `${env:PETCLINIC_DIR:-../spring-petclinic}`, `build: dockerfile:docker/petclinic/Dockerfile`, `jarBuild: "./mvnw -q -DskipTests package"`, `artifact: "target/spring-petclinic-*.jar"`
    - visibility는 tainted가 `private`, petclinic이 `public`
  - `config/ci-public.yaml`은 설계 5.14-1의 내용이다.
  - `docker-pause` 정의는 `DOWN_BLACKHOLE`만 지원한다: inject `[docker, pause, ${chaos.dep.container}]`, recover `[docker, unpause, ${chaos.dep.container}]`, verify `[docker, inspect, -f, "{{.State.Paused}}", ${chaos.dep.container}]`, verifyExpect `"true"`. 나머지 5종은 `unsupported`다.
  - `build.gradle`에 다음을 추가한다:
    - `tasks.register('validateChaosConfig', JavaExec)`: `mainClass = 'com.chaos.config.ConfigCli'`, `classpath = sourceSets.test.runtimeClasspath`, `dependsOn testClasses`, `systemProperty 'chaos.config', configPath`, `systemProperty 'chaos.root', projectDir`
    - `def configPath = project.findProperty('chaos.config') ?: 'chaos-harness.yaml'`
    - `test`와 `chaosReport`에 `dependsOn validateChaosConfig`를 두고, 두 태스크에 같은 시스템 속성 2개를 넘긴다
    - `test`의 includeTags에 `'Unit'`을 추가한다
- [ ] **Step 4: 실행해 통과 확인**: 같은 명령으로 PASS
- [ ] **Step 5: 커밋**: `git commit -m "feat(config): YAML target config with strict validation and substitution"`

### Task 2: 시나리오 카탈로그 + RunPlanner
**REQ-IDs:** REQ-022, REQ-023(계획 부분), REQ-063(ID 부분)

**Files:**
- Create: `src/test/java/com/chaos/plan/{ScenarioId,RunUnit,PlannedCell,RunPlanner}.java`
- Test: `src/test/java/com/chaos/plan/RunPlannerTest.java`

**Interfaces:**
- Produces:
  - `enum ScenarioId`: 다음 필드를 갖는다.
    - `String id()`, `String label()`: 라벨은 `S1 down`, `S1b down-blackhole`, `S2 latency+3s`, `S3 reset`, `S4 pool-exhaust`, `S5 recover`, `S6 table-lock`, `K1 consume-chain`, `K2 catch-up-after-outage`, `I1 freeze`, `I2 kill+restart`, `I3 cpu-throttle 5%`, `I4 memory-pressure 96MB`
    - `Set<Domain> domains()`, `Optional<FaultKind> requiredFault()`, `boolean viaSpi()`
    - `static ScenarioId fromLabel(String)`: 첫 토큰으로 찾는다
    - `static List<ScenarioId> defaults(Domain)`: DB는 `S1,S2,S3,S5,S4,S6`, KAFKA는 `S1,S2,S3,S5,K1,K2`(K1/K2는 kafkaChain이 있는 대상만), REDIS는 `S1,S2,S3,S5`, INSTANCE는 `I1..I4`
  - `record RunUnit(TargetConfig target, String injector /*nullable for INSTANCE-only*/, Map<Domain,Wiring> wiring, Domain domain, List<ScenarioId> scenarios)`
  - `record PlannedCell(String injector, Wiring wiring, Domain domain, String service, ScenarioId scenario)`
    - `String key()`: `injector|wiring|domain|service|id`. wiring 표기는 `proxied`/`direct`/`n/a`
  - `RunPlanner.plan(HarnessConfig) -> List<RunUnit>`
    - 대상 × 주입기마다 실행 단위 1개를 만든다
    - S6(jdbc-side)은 대상당 첫 DB 단위에만 넣는다
    - INSTANCE는 대상당 1개다
    - 같은 대상에 같은 키가 중복되면 앞선 것을 유지한다
  - `RunPlanner.cells(List<RunUnit>) -> List<PlannedCell>`: S6은 `jdbc-side`/DIRECT, I*는 `docker-api`/NA로 고정
  - `RunPlanner.skipped(HarnessConfig) -> List<String>`: 예: `"kafkaChain 대상 없음으로 K1/K2 생략"`, `"KAFKA 대상 0건"`, `"REDIS 대상 0건"`
- Consumes: Task 1의 config 타입과 `FaultKind`(enum만 이 태스크에서 `injector` 패키지에 먼저 만든다)

- [ ] **Step 1: 실패 테스트** `RunPlannerTest`(`@Unit`):
  - `rootConfigReproducesBaselineScope`(REQ-022):
    - 루트 설정의 계획 키 집합 = 기준선 74키 ∪ 추가 7키, 크기는 81
    - 기준선 74키는 `src/test/resources/report-fixtures/baseline-keys.txt`에 둔다. 이 파일은 Task 3의 이관기 규칙으로 만든 기대값으로, 직접 작성한다.
    - 추가 7키: `toxiproxy|proxied|DB|petclinic|S1b`, `docker-pause|proxied|DB|petclinic|{S1,S1b,S2,S3,S5}`, `docker-pause|direct|DB|petclinic|S1b`
  - `spiOutsideCellsNotMultiplied`(REQ-022): petclinic의 S6 셀은 1개(`jdbc-side|direct`)이고, I1 셀은 1개(`docker-api|n/a`)다.
  - `kafkaChainOnlyForConfiguredTargets`(REQ-023): 루트 설정에서는 K1/K2가 analytics에만 있다. 공개 설정에서는 K1/K2 셀이 0개이고, `skipped`에 `"kafkaChain 대상 없음으로 K1/K2 생략"`과 `"KAFKA 대상 0건"`, `"REDIS 대상 0건"`이 들어 있다.
  - `scenarioIdFromBaselineLabel`(REQ-063): `fromLabel("I3 cpu-throttle 5%") == I3`, `fromLabel("S1b down-blackhole") == S1b`
- [ ] **Step 2: 실패 확인**: `./gradlew test --tests 'com.chaos.plan.RunPlannerTest'`
- [ ] **Step 3: 구현**: 위 시그니처대로 구현한다.
- [ ] **Step 4: 통과 확인**
- [ ] **Step 5: 커밋**: `feat(plan): scenario catalog and run planner reproducing baseline scope`

### Task 3: 리포트 모델·저장소·렌더러·변화 분류·기준선 이관
**REQ-IDs:** REQ-037, REQ-039, REQ-040, REQ-041, REQ-063

**Files:**
- Create: `src/test/java/com/chaos/report/{Verdict,Cell,CellStore,ReportRenderer,ChangeClassifier,BaselineMigrator,RenderReportCli}.java`, `docs/reports/2026-08-10-baseline.md`(현재 `docs/resilience-gap-report.md`를 `git show f2e996b:docs/resilience-gap-report.md`로 복사)
- Test: `report/GapReportTest.java`, `report/CellStoreTest.java`, `report/BaselineMigrationTest.java`
- Modify: `build.gradle`(태스크 `migrateBaseline`, `renderReport`)

**Interfaces:**
- Produces:
  - `enum Verdict { PASS, RED, NS, NA, INVALID; String display(); }`
  - `record Cell(String runId, String injector, Wiring wiring, Domain domain, String service, ScenarioId scenario, String label, Verdict verdict, boolean minMet, boolean idealMet, String evidence, String imageId, String sourceRev, String harnessSha, String timestamp)`
    - `String key()`: PlannedCell과 같은 규칙
    - `static Cell judged(...)`: minMet → PASS/RED
  - `CellStore.load(Path) -> CellStore`: 파일이 없으면 빈 저장소
  - `CellStore.merge(Collection<Cell>)`: 같은 키는 새 셀이 이긴다
  - `CellStore.save(Path)`: 임시 파일 + `ATOMIC_MOVE`, 키 정렬 JSON 배열(Jackson)
  - `CellStore.cells() -> List<Cell>`
  - `ChangeClassifier.classify(Map<String,Cell> baseline, Map<String,Cell> current, Set<String> plannedKeys) -> Map<String, Change>`
    - `enum Change { KEPT_PASS, KEPT_RED, KEPT_NA, NEW_RED, RESOLVED, UNJUDGEABLE_NS, UNJUDGEABLE_NA, UNJUDGEABLE_INVALID, CHANGED, NOT_RUN, GONE, NEW }`
    - 분류는 설계 5.14-4 표를 그대로 따른다
  - `ReportRenderer.render(CellStore store, Set<String> currentTargets, Map<String,Cell> baseline, Set<String> plannedKeys, RunMeta meta) -> String`
    - 열: `주입기 | 배선 | 도메인 | 서비스 | 시나리오 | verdict | 최소신호 | 이상신호 | 근거 | 실행`
    - 정렬: 도메인 → 서비스 → 시나리오 순서(enum ordinal) → 주입기
    - 합계 줄: `pass n / red n / N/S n / N/A n / INVALID n`
    - `숨긴 셀 n개(설정 외 대상)`
    - `## 기준선 대비 변화` 절
    - 근거의 `|`는 `/`로, 개행은 공백으로 바꾼다
    - `docs/reports/notes.md`(사람이 쓰는 메모)가 있으면 리포트 맨 끝 `## 메모` 절로 그대로 덧붙인다
  - `BaselineMigrator.migrate(Path baselineMd) -> List<Cell>`: 7열 Markdown을 파싱하고 설계 5.14-3의 고정값을 채운다
  - `BaselineMigrator.main`: `docs/reports/baseline-2026-08-10.json`을 쓰고 `docs/reports/gap-cells.json`에 병합
  - `RenderReportCli.main`: 설정 + 저장소 + 기준선 JSON → `docs/resilience-gap-report.md`
  - `record RunMeta(String runId, String configPath, String harnessSha, List<String> skipped)`
- Consumes: Task 1·2의 `Domain`, `Wiring`, `ScenarioId`, `PlannedCell.key()` 규칙

- [ ] **Step 1: 실패 테스트**
  - `BaselineMigrationTest#migrates74CellsWith12Red`(REQ-040): `docs/reports/2026-08-10-baseline.md` → 다음을 모두 확인한다.
    - 74셀, `RED` 12, `NA` 3(diary, mindgraph, auth-user의 S6)
    - injector가 S6은 `jdbc-side`, I*는 `docker-api`, 나머지는 `toxiproxy`
    - wiring이 S6은 DIRECT, I*는 NA, 나머지는 PROXIED
    - `imageId/sourceRev == "unknown"`, `timestamp == "2026-08-10T00:00:00Z"`, `runId == "baseline-2026-08-10"`, `harnessSha == "f2e996b"`
    - label이 원문 그대로(`I3 cpu-throttle 5%`)
    - 키 집합이 `report-fixtures/baseline-keys.txt`와 같음
  - `GapReportTest`:
    - `verdictStoredAndTotalsPerVerdict`(REQ-037): 5종이 섞인 저장소를 렌더링하면 각 행의 verdict 열이 맞고, 합계 줄이 `pass 1 / red 1 / N/S 1 / N/A 1 / INVALID 1`
    - `roundTripAndHiddenCount`(REQ-039): save→load→save 결과의 바이트가 같다. 새 셀이 이긴다. 설정 외 대상 2셀이면 `숨긴 셀 2개(설정 외 대상)`
    - `changeClassification`(REQ-041): 전이 표의 모든 칸을 픽스처로 만들고 `Change`를 단언한다(파라미터화). 숨긴 대상은 변화 절에 없다.
    - `keyUsesScenarioId`(REQ-063): 이관 셀과 새 셀이 같은 (injector, wiring, domain, service, S1)이면 병합 후 1개다.
    - `evidenceEscaped`(Review Focus 2): 근거가 `a|b\nc`이면 행에 `a/b c`
  - `CellStoreTest#saveIsAtomic`(Review Focus 1): save 도중 임시 파일 rename이 실패하도록 대상 경로를 디렉터리로 만들어 두면, 예외가 나고 기존 파일 내용이 그대로다.
- [ ] **Step 2: 실패 확인**: `./gradlew test --tests 'com.chaos.report.*'`
- [ ] **Step 3: 구현**: build.gradle에 `migrateBaseline`·`renderReport` JavaExec를 추가한다(시스템 속성 `chaos.config`, `chaos.root`).
- [ ] **Step 4: 통과 확인** 후 `./gradlew migrateBaseline`을 실행해 `docs/reports/baseline-2026-08-10.json`과 `docs/reports/gap-cells.json`을 생성한다(각각 74셀).
- [ ] **Step 5: 커밋**: `feat(report): explicit verdicts, cell store, renderer, baseline migration`

### Task 4: 주입기 SPI 타입 + StackWiring + ChaosStack 재구성 + ToxiproxyInjector
**REQ-IDs:** REQ-024(구현 기반), REQ-030(배선), REQ-049(run-ids)

**Files:**
- Create: `injector/{FaultInjector,FaultHandle,Verification,FaultSpec,InjectionPoint,StackSpec,StackContext,UnsupportedFaultException,RestoreFailedException,ToxiproxyInjector,Injectors}.java`, `support/StackWiring.java`
- Modify: `support/ChaosStack.java`, `support/Dependency.java`(포트·이름 제거)
- Delete: `support/Faults.java`, `support/Targets.java`, `support/ChaosTarget.java`(호출처는 Task 5·8·10에서 바꾼다. 이 태스크 커밋 시점에 컴파일이 깨지지 않도록 기존 테스트 클래스는 `@Disabled`로 두지 않고, 이 태스크에서 함께 최소 수정한다. 즉 `Targets.X`를 `HarnessConfig.load(...).target("x")`로 바꾸는 기계적 치환만 한다.)

**Interfaces:**
- Produces:
  - SPI는 설계 5.3 시그니처 그대로다.
  - `record FaultSpec(FaultKind kind, Dependency dependency, Map<String,Long> params)`
    - 팩토리 `down(dep)`, `blackhole(dep)`, `latency(dep, ms)`, `reset(dep)`, `timeout(dep, ms)`, `bandwidth(dep, kbps)`
  - `StackWiring`: `int proxyPort(Dependency)`(DB 8666, KAFKA 8667, REDIS 8668), `String proxyName(Dependency)`, `Wiring wiring(Dependency)`
  - `ChaosStack` 생성 방법:
    - `ChaosStack.forTarget(TargetConfig t, Map<Domain,Wiring> wiring, FaultInjector injector)`
    - `ChaosStack.infraOnly(DbKind kind, FaultInjector injector)`: 서비스 없음, 스키마 `chaos`
  - `ChaosStack` 메서드: `start()`, `baseUri()`, `probeConnection()`(타임아웃 포함), `directDbConnection()`, `sqlFaults()`, `instanceFaults()`, `kafkaBootstrapForHost()`, `context() -> StackContext`, `injector()`, `close()`
    - 기동 순서: DB → toxiproxy → redis → kafka → `injector.customize(spec)`(서비스 기동 전) → proxy 생성 → 서비스 기동 → `injector.onStackStarted(ctx)`
    - direct 배선이면 서비스 env의 호스트가 `db:<dbPort>`(또는 `redis:6379`)다
  - `StackContext`:
    - `String containerId(String role)`: role = `service`/`db`/`kafka`/`redis`/추가 alias
    - `Optional<Proxy> proxy(Dependency)`, `Wiring wiring(Dependency)`, `Network network()`, `String runId()`
    - `Map<String,String> vars(Dependency)`: `dep.container`, `dep.host`, `dep.port`, `service.container`, `run.id`
  - `StackSpec`: `addContainer(GenericContainer<?>, String alias)`, `serviceEnv(String, String)`, `serviceCapAdd(String)`, `serviceBind(String host, String container)`, `Wiring wiring(Dependency)`
  - `ToxiproxyInjector implements FaultInjector`: `name() = "toxiproxy"`, `InjectionPoint.NETWORK_PROXY`, 6종 지원
    - `DOWN_REFUSE` = `proxy.disable()`
    - `DOWN_BLACKHOLE` = `timeout` toxic 0
    - `TIMEOUT` = `timeout` toxic(ms)
    - `LATENCY`, `RESET`, `BANDWIDTH`는 기존 매핑
    - `verifyActive`: DOWN_REFUSE면 프록시 disabled, 그 외는 toxic 존재
    - `verifyClean`: enabled이고 toxic 0
  - `Injectors.create(String name, HarnessConfig cfg) -> FaultInjector`
  - `ChaosStack.RUN_ID`는 기동 시 `build/chaos/run-ids.txt`에 덧붙인다(중복 없이).
- Consumes: Task 1 config, Task 2 `Domain`

- [ ] **Step 1**: 기존 게이트 테스트가 새 API로 컴파일되도록 기계적 치환을 한다. 이것이 이 태스크의 "실패 테스트"다. `./gradlew compileTestJava`가 새 시그니처 부재로 실패하는지 확인한다.
- [ ] **Step 2**: SPI·StackWiring·ToxiproxyInjector·ChaosStack을 구현한다.
- [ ] **Step 3**: `./gradlew test -Pchaos.config=config/ci-public.yaml --tests 'com.chaos.ServicePreconditionTest'` → petclinic 1건 PASS. `chaos-petclinic:local`은 로컬에 있다.
- [ ] **Step 4**: 커밋: `refactor(stack): injector SPI, stack-owned toxiproxy wiring, ToxiproxyInjector`

### Task 5: self-test 재작성(infraOnly × 주입기) + SqlFaultsSelfTest 이관
**REQ-IDs:** REQ-024, REQ-054, REQ-047(일부), 개정 REQ-002/003/004/005/009

**Files:**
- Modify: `selftest/HarnessSelfTest.java`(재작성), `selftest/SqlFaultsSelfTest.java`
- Test: 위 파일 자체

**Interfaces:**
- Consumes: `ChaosStack.infraOnly`, `Injectors.create`, `FaultSpec` 팩토리, `Verification`
- Produces: 프로브 헬퍼 `Symptom probeSymptom(ChaosStack)`
  - `record Symptom(SymptomKind kind, long ms)`
  - `enum SymptomKind { OK, REFUSED, TIMEOUT, CLOSED, RESET }`: 예외 타입·메시지로 분류한다. MySQL은 `CommunicationsException` + cause, PG는 `PSQLException` + SQLState `08xxx`, 타임아웃은 `SocketTimeoutException` cause.

- [ ] **Step 1: 실패 테스트** `HarnessSelfTest`(`@HarnessSelfTestTag`, `@TestInstance(PER_CLASS)`, 엔진별 `@Nested` 클래스 PG/MYSQL, 스택은 `@BeforeAll`로 엔진당 1회):
  - `faultSymptoms(FaultKind)`(파라미터화, `@DisplayName("REQ-024: …")`): 요구사항명세 REQ-024의 판정식 표 수치를 그대로 쓴다. 블록 전체를 `assertTimeoutPreemptively(30s)`로 감싼다(REQ-054). close 후 `verifyClean == INACTIVE`이고 10초 안에 `OK`. 이를 2회 반복하고 두 회의 `SymptomKind`가 같다.
  - `probeTimeoutsConfigured`(REQ-054): `probeConnection()` URL에 엔진별 타임아웃 문자열이 들어 있다.
  - docker-pause 관련 테스트는 Task 6에서 추가한다.
- [ ] **Step 2**: `SqlFaultsSelfTest`를 `infraOnly(POSTGRES)`/`infraOnly(MYSQL)`로 바꾼다. 단언은 유지한다.
- [ ] **Step 3: 실패 확인 → 구현 보완 → 통과**: `./gradlew test -Pchaos.config=config/ci-public.yaml --tests 'com.chaos.selftest.*'`
- [ ] **Step 4: 커밋**: `test(selftest): infra-only stacks, six fault kinds with measured symptoms`

### Task 6: CommandInjector
**REQ-IDs:** REQ-025, REQ-026, REQ-031

**Files:**
- Create: `injector/CommandInjector.java`, `injector/CommandTimeoutException.java`
- Test: `injector/CommandInjectorTest.java`(`@Unit`), `selftest/HarnessSelfTest.java`(docker-pause 케이스 추가)

**Interfaces:**
- Produces: `CommandInjector(String name, CommandInjectorConfig cfg, Path workDir)`, `InjectionPoint.CONTAINER_RUNTIME`
  - 출력 파일: `build/chaos/<runId>/cmd/<seq>.{out,err}`
  - `String lastOutputHead()`: 앞 2KB
- Consumes: Task 4 SPI, Task 1 `Substitution.chaosVars`

- [ ] **Step 1: 실패 테스트** `CommandInjectorTest`:
  - `timeoutKillsDescendants`: inject `["sh","-c","sleep 120 & echo $! > <tmp>/child; wait"]`, timeoutSeconds 2 → 3초 안에 `CommandTimeoutException`. 파일에 기록된 자식 PID에 대해 `ProcessHandle.of(pid)`가 비었거나 alive가 아님.
  - `noShellInterpretation`: argv `["sh","-c","exit 0"]`이 아니라 `["echo","a;touch <TempDir>/x"]` → `<TempDir>/x`가 없음
  - `recoverRetriedOnce`: recover `["sh","-c","echo x >> <tmp>/count; exit 1"]` → close 시 `RestoreFailedException`, count 파일 2줄
  - `largeOutputNoDeadlock`: inject `["sh","-c","head -c 1048576 /dev/zero | tr '\\0' a"]` → 10초 안에 끝나고 `lastOutputHead().length() <= 2048`
  - `injectFailureRunsRecover`(Review Focus 4): inject `exit 3`, recover는 마커 파일 생성 → 주입 예외가 나고 마커 파일이 있음
  - `unverifiedWithoutVerify`(REQ-025): verify 없는 항목 → `verifyActive()==UNVERIFIED`
  - `unsupportedThrows`(REQ-026): LATENCY → `UnsupportedFaultException`
- [ ] **Step 2**: HarnessSelfTest에 추가한다:
  - `dockerPauseBlackhole`(REQ-025): infraOnly(PG)와 docker-pause → ACTIVE, `TIMEOUT` 증상(2~5초), close 후 INACTIVE와 10초 안에 OK
  - `dockerPauseUnsupported`(REQ-026): LATENCY → 예외, `docker inspect` Paused=false
- [ ] **Step 3: 구현** → `./gradlew test --tests 'com.chaos.injector.*' --tests 'com.chaos.selftest.HarnessSelfTest'` PASS
- [ ] **Step 4: 커밋**: `feat(injector): command injector with argv exec, timeouts, retrying recover`

### Task 7: ScenarioJudge + ScenarioRunner(원복·판정 규칙)
**REQ-IDs:** REQ-028(unit), REQ-032, REQ-033, REQ-034, REQ-035, REQ-036(unit), REQ-061

**Files:**
- Create: `scenario/{ScenarioEnv,StackScenarioEnv,ScenarioJudge,ScenarioRunner}.java`
- Delete: `scenario/DependencyScenarios.java`
- Test: `scenario/ScenarioJudgeTest.java`, `scenario/ScenarioRunnerTest.java`(`@Unit`, 가짜 env·주입기)

**Interfaces:**
- Produces:
  - `interface ScenarioEnv { String baseUri(); HttpProbe.Result probe(String path, int sec); boolean awaitBaseline(String path, int status, int sec); HttpProbe.PoolResult concurrent(String path, int n, int sec); AutoCloseable holdTableLock(String table) throws Exception; FaultInjector injector(); String imageId(); String sourceRev(); }`
  - `ScenarioJudge`: 기존 판정식을 그대로 옮긴 순수 함수
    - `static Judgement s1(Result r)`: min = responded, ideal = 503
    - `s2`: min = responded, ideal = responded && ≥500
    - `s3`: min = responded, ideal = isHttp && <500
    - `s4(PoolResult)`: min = allResponded, ideal = allResponded && maxMs < 15000
    - `s5(boolean recovered)`
    - `s6(Result)`: min = responded, ideal = isHttp && ≥500
    - S1b는 `s1`을 재사용한다
    - `record Judgement(boolean minMet, boolean idealMet, String evidence)`
  - `ScenarioRunner.run(RunUnit unit, ScenarioEnv env, RunContext ctx) -> List<Cell>`. 규칙은 설계 5.3 규칙표와 5.14-12다:
    - baseline 실패 → 전 셀 `INVALID(baseline 실패)`
    - 미지원 → NS
    - lockTable 없음 → NA
    - verifyActive INACTIVE → INVALID(주입 실패). 그래도 close와 verifyClean은 한다.
    - verifyActive UNVERIFIED → 근거에 접미 ` (주입 미검증)`
    - 원복 실패/ACTIVE → 측정 셀에 ` restore-failed`, 나머지 `INVALID(선행 원복 실패)`, `env` 폐기 플래그
    - verifyClean INACTIVE인데 baseline 미복귀 → 나머지 `INVALID(baseline 미복귀)`
    - 각 시나리오 경계마다 `Journal.record(...)`로 verifyClean 결과를 남긴다(Journal은 Task 9. 이 태스크에서는 `RunContext.journal()`이 no-op 구현을 돌려줘도 된다)
  - `StackScenarioEnv(ChaosStack, TargetConfig)`
- Consumes: Task 2 `RunUnit`, `ScenarioId`, Task 3 `Cell`, `Verdict`, Task 4 SPI

- [ ] **Step 1: 실패 테스트**
  - `ScenarioJudgeTest#sameProbeSameVerdictAcrossInjectors`(REQ-028): 같은 `Result`이면 주입기 이름이 달라도 `Judgement`가 같다. 기준선 판정과의 회귀를 막기 위해 S1~S6 각각의 경계값(503, 500, 499, 15000ms)도 확인한다.
  - `ScenarioRunnerTest`:
    - `unsupportedRecordsNs`(REQ-032)
    - `notApplicableRecordsNa`(REQ-033)
    - `injectionInactiveRecordsInvalid`(REQ-034): 프로브 호출 0회, close 1회
    - `unverifiedAppendsMarker`(REQ-034)
    - `restoreFailureKeepsMeasuredAndInvalidatesRest`(REQ-035): 2번째 원복에서 실패하면 셀 1·2는 측정값, 2번 근거에 `restore-failed`, 3번 이후는 `INVALID(선행 원복 실패)`, 폐기 플래그 true
    - `unverifiedCleanWithoutBaselineTreatedAsRestoreFailure`(REQ-035)
    - `baselineNotRecoveredInvalidatesRest`(REQ-036)
    - `baselineFailureRecordsInvalid`(REQ-061)
- [ ] **Step 2: 실패 확인** → **Step 3: 구현** → **Step 4: 통과**: `./gradlew test --tests 'com.chaos.scenario.*'`
- [ ] **Step 5: 커밋**: `feat(scenario): pure judge and runner enforcing restore/verdict rules`

### Task 8: RunContext + 시나리오 테스트 클래스 이관 + 0건 skip
**REQ-IDs:** REQ-038, REQ-060, REQ-023(E2E), 개정 REQ-006a~f/014~016

**Files:**
- Create: `report/RunContext.java`
- Modify: `DbFaultScenarioTest`, `KafkaFaultScenarioTest`, `RedisFaultScenarioTest`, `KafkaChainScenarioTest`, `InstanceFaultScenarioTest`, `build.gradle`(chaosReport 시스템 속성, `finalizedBy renderReport`)

**Interfaces:**
- Produces: `RunContext`(JVM 싱글톤 `RunContext.current()`)
  - `String runId()`: `yyyyMMdd-HHmmss-<4hex>`
  - `Path dir()`: `build/chaos/<runId>`
  - `void add(Cell)`: `cells.jsonl`에 즉시 append
  - `void skip(String)`, `writeMeta()`: `meta.json` = `{runId, configPath, harnessSha, skipped[]}`
  - `String harnessSha()`: `git rev-parse --short HEAD`
  - `Journal journal()`
  - `@AfterAll`의 공통 종료 처리는 `RunContext.finish()`다: 저장소 병합과 meta 기록
- 각 시나리오 클래스의 `@MethodSource`는 `RunPlanner.plan(cfg)`에서 자기 도메인 단위를 걸러 쓰고, `@ParameterizedTest(allowZeroInvocations = true)`를 쓴다(JUnit 5.11에서 지원하는지 확인하고, 없으면 5.12로 올린다). 0건이면 `RunContext.skip("<DOMAIN> 대상 0건")`.
- `KafkaChainScenarioTest`는 `kafkaChain` 블록을 사용한다. 대상이 없으면 skip과 기록.
- `InstanceFaultScenarioTest`의 셀은 `docker-api`/NA이고 판정식은 그대로다.
- baseline 실패는 `Assumptions` 대신 `ScenarioRunner` 규칙(REQ-061)을 따른다. INSTANCE·K1/K2 클래스도 같은 방식으로 `INVALID(baseline 실패)`를 기록한다.

- [ ] **Step 1**: `./gradlew chaosReport -Pchaos.config=config/ci-public.yaml`(이관 전) → 실패하거나 KAFKA 0건 오류가 나는지 확인한다.
- [ ] **Step 2**: 구현한다.
- [ ] **Step 3**: 같은 명령을 다시 실행한다. BUILD SUCCESSFUL이어야 하고, `build/chaos/<runId>/cells.jsonl`에 petclinic 셀(toxiproxy DB 6 + S1b + docker-pause 5 + direct 1 + INSTANCE 4 = 17)이 있어야 한다. `meta.json`의 `skipped[]`에는 KAFKA/REDIS/K1·K2 문구가 있어야 한다.
- [ ] **Step 4: 커밋**: `feat(report): run context, provenance per cell, planner-driven scenario classes`

### Task 9: 주입기 저널
**REQ-IDs:** REQ-042, REQ-036(원자료)

**Files:**
- Create: `report/Journal.java`, `report/JournalSummary.java`
- Test: `report/JournalTest.java`(`@Unit`)

**Interfaces:**
- Produces:
  - `Journal.record(JournalEntry)`: `record JournalEntry(String runId, String harnessSha, String target, String scenarioId, FaultKind kind, long injectMs, long recoverMs, Verification verifyActive, Verification verifyClean, String error, String source /*selftest|report*/)` → `journal.jsonl`
  - `JournalSummary.render(String injector, InjectorMeta meta, List<JournalEntry> reportEntries) -> String`
    - `record InjectorMeta(InjectionPoint point, List<String> caps, List<String> sidecars, List<String> env)`: `customize()` 호출 동안 `StackSpec`이 기록한다
  - 리포트 실행 종료 시 `docs/injector-journal/<injector>.md`를 다시 생성한다(source=report 행만 사용).
  - self-test는 source=selftest로 기록하고 docs는 건드리지 않는다.
- [ ] **Step 1: 실패 테스트** `JournalTest`:
  - `summaryAggregates`: 입력 10행 → FaultKind별 건수, p50/p95(nearest-rank), 실패와 INVALID 건수, 대표 사유(최빈 error 1개)
  - `selftestEntriesExcludedFromSummary`
- [ ] **Step 2~4**: 구현하고 통과를 확인한다. ToxiproxyInjector·CommandInjector·ScenarioRunner·HarnessSelfTest가 저널을 남기도록 연결한다.
- [ ] **Step 5: 커밋**: `feat(report): injector journal raw entries and report-only summaries`

### Task 10: 확장점 self-test + 서비스 경유 실증 + 누수 게이트
**REQ-IDs:** REQ-029, REQ-030(self-test), REQ-062, REQ-049, REQ-017(E2E), REQ-047

**Files:**
- Create: `selftest/InjectorExtensionSelfTest.java`, `selftest/SidecarProbeInjector.java`
- Modify: `ServicePreconditionTest.java`, `gate/LeakGateTest.java`

**Interfaces:**
- Consumes: `ChaosStack.forTarget`, `StackSpec`, `StackContext`, `HarnessConfig.publicTargets()`
- `SidecarProbeInjector`: `customize`에서 `alpine:3.20` 사이드카(`sleep 600`, alias `probe-sidecar`)와 서비스 env `CHAOS_SIDECAR=1`을 추가하고, `onStackStarted`에서 받은 컨테이너 ID를 필드에 보관한다. 지원 FaultKind는 없다.

- [ ] **Step 1: 실패 테스트**
  - `InjectorExtensionSelfTest#sidecarCustomization`(REQ-029): 공개 대상 1개로 기동한다. 사이드카에 라벨 `test-run=RUN_ID`가 있고, 서비스 env에 `CHAOS_SIDECAR=1`이 있으며(`docker inspect`), 보관한 ID가 `containerId("service")`와 같다. close 후 사이드카가 없다.
  - `InjectorExtensionSelfTest#directWiringDb`(REQ-030): `wiring {DB: DIRECT}`로 기동하면 서비스 env `SPRING_DATASOURCE_URL`에 `//db:`가 들어 있고 `context().wiring(DB) == DIRECT`
  - `ServicePreconditionTest#dbFaultReachesServiceThroughProxy`(REQ-062): DOWN_REFUSE 주입 → `stimulus` 프로브가 baseline과 다름(5xx 또는 timeout, 15초), close 후 30초 안에 baseline 복귀. petclinic은 기준선상 S1이 hang이므로 timeout으로 판정된다.
  - `ServicePreconditionTest#stack_starts_and_baseline_ok`: 설정의 대상 전부(REQ-017 E2E)
  - `LeakGateTest#noResidualContainers`(REQ-049): close 후 `run-ids.txt`의 모든 id로 컨테이너·네트워크·이미지 0. 대상은 설정의 첫 public 대상이고, 없으면 첫 대상과 경고.
- [ ] **Step 2~4**: 구현하고 `./gradlew test -Pchaos.config=config/ci-public.yaml`(전체 게이트) PASS를 확인한다.
- [ ] **Step 5: 커밋**: `test(gate): extension-point self-test, service-through-proxy proof, scoped leak gate`

### Task 11: ReportVerifier + `verifyReport`
**REQ-IDs:** REQ-059, REQ-027, REQ-028(E2E), REQ-030(리포트), REQ-036(E2E), REQ-038, REQ-042(요약 생성), REQ-060, REQ-023(E2E)

**Files:**
- Create: `report/ReportVerifier.java`, `report/VerifyReportCli.java`, `src/test/resources/report-fixtures/run-ok/**`
- Test: `report/ReportVerifierTest.java`(`@Unit`)
- Modify: `build.gradle`(`verifyReport` JavaExec, `mustRunAfter chaosReport`, `ignoreFailures` 없음)

**Interfaces:**
- Produces: `ReportVerifier.verify(Path runDir, CellStore store, HarnessConfig cfg) -> List<String> violations`. 검사 항목:
  - 산출물 존재
  - `meta.skipped`가 `RunPlanner.skipped(cfg)`를 포함
  - S1/S1b 분리: toxiproxy는 둘 다 판정 셀, docker-pause는 S1·S2·S3·S5가 NS이고 S1b는 판정 셀
  - 판정 셀 근거가 정규식 `^(status=\d+ \(\d+ms, \d+B\)|무한 hang|연결 실패\[)` 중 하나로 시작함(접미 허용)
  - direct 셀 존재(설정에 direct runs가 있을 때)
  - 각 SPI 시나리오마다 journal 행의 verifyClean이 INACTIVE 또는 UNVERIFIED
  - 모든 셀의 출처 필드가 비어 있지 않음
  - 리포트에 쓰인 주입기마다 `docs/injector-journal/<injector>.md` 존재
  - 계획된 키가 이번 runId 셀에 모두 있음
- `VerifyReportCli.main`: 최신 runDir(이름 정렬 최댓값)을 고른다. 위반이 있으면 출력하고 `exit(1)`, 산출물이 없으면 `exit(1)` + "산출물 없음".

- [ ] **Step 1: 실패 테스트** `ReportVerifierTest`:
  - `okFixturePasses`
  - `detectsEachViolation`(파라미터화: 위 항목마다 픽스처를 1개씩 변형)
  - `failsWhenNoArtifacts`
  - `kafkaChainSkipRecorded`
  - `s1AndS1bDistinct`
  - `evidenceFormatMatches`
  - `directCellExists`
  - `verifyCleanRecordedPerScenario`
  - `cellsHaveProvenance`
  - `journalSummaryGenerated`
  - `emptyDomainsSkippedRecorded`
- [ ] **Step 2~4**: 구현하고 통과를 확인한다. 이어서 `./gradlew chaosReport verifyReport -Pchaos.config=config/ci-public.yaml` → BUILD SUCCESSFUL.
- [ ] **Step 5: 커밋**: `feat(report): strict verifyReport over run artifacts`

### Task 12: 이미지 빌드·라벨·노후 감지
**REQ-IDs:** REQ-044, REQ-045, REQ-046, 개정 REQ-012

**Files:**
- Create: `image/ImageBuilder.java`, `image/BuildImagesCli.java`, `image/ImageFreshness.java`
- Modify: `scripts/build-images.sh`(래퍼), `ServicePreconditionTest`(노후 점검 호출), `build.gradle`(`buildImages` JavaExec, `-Pchaos.targets`, `chaos.strictImages` 시스템 속성)
- Test: `image/ImageFreshnessTest.java`(`@HarnessSelfTestTag`, docker + 임시 git 저장소)

**Interfaces:**
- Produces:
  - `ImageBuilder.build(TargetConfig) -> BuildResult(ok, message)`: `docker build --label org.opencontainers.image.revision=<sha> --label chaos.dirty=<bool> --label chaos.ref=<branch|detached> [--label chaos.dockerfile.sha=<sha256>] -t <image> <ctx>`. 하니스 Dockerfile을 쓰면 jarBuild → artifact glob(`*sources*` 제외) → 임시 ctx에 `app.jar`와 Dockerfile을 복사한다.
  - `BuildImagesCli.main`: `chaos.targets` 필터, 대상별 결과 출력, 실패가 있으면 `exit(1)`과 실패 목록
  - `ImageFreshness.check(TargetConfig, String imageRef) -> FreshnessReport(List<String> reasons, boolean skipped)`
  - `ImageFreshness.enforce(report, boolean strict)`: strict이고 reasons가 비어 있지 않으면 `AssertionError`, 아니면 경고 출력
  - `build-images.sh`: `authuser` → `auth-user` 별칭 치환 후 `./gradlew buildImages -Pchaos.targets=<csv>`, `PETCLINIC_DIR`는 env로 전달
- [ ] **Step 1: 실패 테스트** `ImageFreshnessTest`:
  - `detectsEachStaleReason`(파라미터화 6사유, 임시 git 저장소 + `FROM alpine:3.20` 이미지에 라벨 조작, `test-run` 라벨)
  - `strictFailsWarnOtherwise`
  - `skipsWhenNoSourceDir`
  - `builtImageHasLabels`(REQ-045, 임시 git 저장소 + `docker-build` 방식)
  - `@AfterAll`에서 `test-run=RUN_ID` 이미지 `rmi`, 잔존 0 단언
- [ ] **Step 2~4**: 구현하고 통과를 확인한다. 이어서 `./gradlew buildImages -Pchaos.config=config/ci-public.yaml`(로컬 petclinic sibling 필요, Task 16에서 clone. 없으면 이 단계는 Task 16에서 확인)
- [ ] **Step 5: 커밋**: `feat(image): config-driven buildImages with provenance labels and freshness check`

### Task 13: 게이트 커버리지 + 빌드 계약 스크립트
**REQ-IDs:** REQ-021, REQ-048, REQ-044(부분 실패 검증), 개정 REQ-010

**Files:**
- Modify: `build.gradle`(`verifyGateCoverage`, `writeTaskNames`), `gate/BuildTaskTest.java`
- Create: `scripts/verify-build-contracts.sh`, `src/test/resources/config-fixtures/invalid-unknown-key.yaml`, `config-fixtures/missing-source.yaml`

**Interfaces:**
- `verifyGateCoverage`: `build/test-results/test/*.xml`을 읽고, 기대 목록 `gateExpectedClasses`(build.gradle에 리스트로 명시)마다 skip이 아닌 testcase가 1건 이상인지 본다. `-Ptags`/`--tests`(`gradle.startParameter.taskRequests`에서 `--tests` 감지)가 있으면 경고 후 생략한다. `test.finalizedBy verifyGateCoverage`. `-Pchaos.extraExpected=<FQCN>`으로 기대 목록에 추가할 수 있다(계약 스크립트용).
- `writeTaskNames`: `build/chaos/gradle-tasks.txt`, `test.dependsOn`
- `verify-build-contracts.sh`(`set -euo pipefail`, `trap` 정리):
  1. 잘못된 설정으로 `test`/`chaosReport`/`buildImages`가 각각 non-zero이고 `git diff --exit-code -- docs/reports docs/resilience-gap-report.md docs/injector-journal`가 통과
  2. `./gradlew test -Pchaos.config=config/ci-public.yaml -Pchaos.extraExpected=com.chaos.DoesNotExistTest --tests 'com.chaos.config.*'`는 `--tests` 때문에 생략되므로 쓰지 않는다. 대신 `./gradlew verifyGateCoverage -Pchaos.extraExpected=com.chaos.DoesNotExistTest`를 직전 게이트 결과 위에서 실행해 non-zero인지 본다.
  3. `missing-source.yaml`로 `buildImages`가 non-zero이고 출력에 실패 목록 포함
  - 각 단계 결과를 `PASS/FAIL`로 출력하고, 하나라도 FAIL이면 exit 1
- `BuildTaskTest#tagContract`: `Unit` 태그 추가 단언
- [ ] **Step 1**: 스크립트를 먼저 쓰고 실행해 실패(태스크 부재)를 확인한다.
- [ ] **Step 2**: build.gradle을 구현한다.
- [ ] **Step 3**: `./gradlew test -Pchaos.config=config/ci-public.yaml && scripts/verify-build-contracts.sh` → 모든 단계 PASS
- [ ] **Step 4: 커밋**: `build: gate coverage verification and out-of-process build contract checks`

### Task 14: 문서 드리프트 점검 + 문서 정정
**REQ-IDs:** REQ-055, REQ-056, REQ-058

**Files:**
- Create: `docs/DocDriftTest.java`(패키지 `com.chaos.docs`, `@Unit`)
- Modify: `README.md`, `docs/db-chaos-guide.md`, `docs/superpowers/requirements/2026-07-20-spring-chaos-harness-requirements.md`(매트릭스 정정, REQ-014~016 행, 축약 풀기, 개정 표시)

**Interfaces:**
- `DocDriftTest`:
  - `referencesExist`: 스캔 범위는 REQ-055 열거. `./gradlew <task>`는 `build/chaos/gradle-tasks.txt`와 대조하고, `` `XxxTest` ``/`` `XxxTest#m` ``(`[..]` 접미 제거)는 `Class.forName("com.chaos..." 탐색)`과 메서드 존재로 대조한다. 테스트 클래스는 `src/test/java`에서 단순 이름 → FQCN 색인으로 찾는다.
  - `detectsMissingTask`: 임시 README 픽스처에 `./gradlew fooBar`를 넣으면 위반 1건
  - `readmeStatesTrustBoundary`: README에 `신뢰 경계`와 `argv` 문자열이 있음
- README 개정: 개요, 요구 사항, Quickstart(공개 대상), 전체 실행(루트 설정), 설정 파일 레퍼런스(필드 표 요지), 주입기(toxiproxy, command, 신뢰 경계), 리포트(verdict 5종, 저장소, 기준선 변화), CI, 문서 표. petclinic URL은 `https://github.com/baekchangjoon/spring-petclinic`. `writing-documentation` 스킬 규칙을 따른다.
- [ ] **Step 1**: 테스트를 작성하고 실행한다. 현재 문서에서 위반이 나와 FAIL이어야 한다.
- [ ] **Step 2**: 문서를 정정한다.
- [ ] **Step 3**: 테스트 PASS
- [ ] **Step 4: 커밋**: `docs: fix drift, rewrite README for config/injectors/CI, add doc drift test`

### Task 15: CI
**REQ-IDs:** REQ-050, REQ-051, REQ-052, REQ-053, REQ-042(CI diff 단계), REQ-049(CI 누수)

**Files:**
- Create: `.github/workflows/gate.yml`
- Modify: `.github/workflows/sonar.yml`(JDK 21)

**Interfaces:**
- `gate.yml`:
  - `on: push(main), pull_request, workflow_dispatch(inputs.report: boolean)`
  - job `gate`: 하니스를 `path: spring-chaos-harness`로, `baekchangjoon/spring-petclinic`을 `path: spring-petclinic`으로 체크아웃한다. 이어서 `setup-java 21 temurin` → `./gradlew buildImages test -Pchaos.config=config/ci-public.yaml -Pchaos.strictImages=true` → `scripts/verify-build-contracts.sh` → `git diff --exit-code -- docs/injector-journal docs/reports docs/resilience-gap-report.md` → `docker ps -a --filter label=test-run -q | wc -l`이 0인지 확인 → `build/chaos/**`·`build/test-results/**`를 artifact로 업로드(항상)
  - job `tainted`: 첫 step `env: T: ${{ secrets.TAINTED_READ_TOKEN }}`, `if [ -z "$T" ]`이면 summary에 `tainted 게이트 건너뜀: 시크릿 없음`을 쓰고 output `run=false`. 이후 step은 `if: steps.check.outputs.run == 'true'`
  - job `report`: `if: github.event_name == 'workflow_dispatch' && inputs.report`. gate와 같은 준비 후 `./gradlew buildImages chaosReport verifyReport -Pchaos.config=config/ci-public.yaml`, artifact 업로드
- `sonar.yml`: `java-version: '21'`
- [ ] **Step 1**: 워크플로를 작성하고 `actionlint`가 있으면 검사한다. 없으면 YAML 파싱만 확인한다(`python3 -c 'import yaml…'`).
- [ ] **Step 2**: 커밋: `ci: run gate on public config, tainted gate behind secret, manual report job`
- [ ] **Step 3**: 브랜치를 push하고 PR(draft)을 열어 `gate`·`tainted`·`sonar` run을 확인한다. 실패하면 수정 후 재push한다. 이어서 `gh workflow run gate.yml --ref feat/config-injector-spi -f report=true`로 report job을 실행해 확인한다. run URL을 매트릭스 증거로 기록한다.

### Task 16: 로컬 전체 실행 + 리포트 갱신
**REQ-IDs:** REQ-043, REQ-047(로컬)

- [ ] **Step 1**: `~/workspace_claude-code/spring-petclinic`이 없으면 `git clone https://github.com/baekchangjoon/spring-petclinic ../spring-petclinic`(main)으로 받는다. tainted 5개 작업트리가 clean한지 확인한다(`git -C ../tainted-spring-x status --porcelain`이 비어 있어야 함. 아니면 중단하고 보고).
- [ ] **Step 2**: `./gradlew buildImages -Pchaos.strictImages=true` → 6개 이미지가 빌드된다.
- [ ] **Step 3**: `./gradlew test -Pchaos.strictImages=true`(루트 설정 게이트) → green, 누수 0
- [ ] **Step 4**: `./gradlew chaosReport verifyReport` → green. 리포트의 "기준선 대비 변화" 절을 검토하고, `해소` 셀이 있으면 원인을 조사해 리포트 하단 메모(렌더러가 `docs/reports/notes.md`를 덧붙임. 이 파일은 사람이 쓴다)에 기록한다.
- [ ] **Step 5: 커밋**: `docs(report): refresh gap report with current images`

### Task 17: 외부인 quickstart 검증
**REQ-IDs:** REQ-057

- [ ] **Step 1**: 맥락 없는 서브에이전트(general-purpose)에게 빈 디렉터리(scratchpad)에서 브랜치 `feat/config-injector-spi`의 README Quickstart만 보고 수행하게 한다. 지시문에 이 프로젝트에 대한 정보는 넣지 않는다.
- [ ] **Step 2**: 막힌 지점을 README에 반영하고 재수행해 완주를 확인한다. `docs/onboarding-check-2026-11.md`에 기록한다.
- [ ] **Step 3: 커밋**: `docs: onboarding check record`

### Task 18: 마무리 게이트
**REQ-IDs:** 전부(매트릭스 확인)

- [ ] **Step 1**: 두 요구사항명세 매트릭스의 Status를 실제 테스트 결과로 갱신하고, CI 증거 링크를 기록한다. 대상 47개가 🟢인지 확인한다.
- [ ] **Step 2**: 전체 회귀를 실행한다: `./gradlew test -Pchaos.config=config/ci-public.yaml && ./gradlew test && scripts/verify-build-contracts.sh` + 누수 0
- [ ] **Step 3**: spec-compliance 리뷰(general-purpose, 설계와 요구사항명세 대조) → code-quality 리뷰(`pr-review-toolkit:code-reviewer`, SonarQube 연동 여부 확인). 모든 finding을 triage한다.
- [ ] **Step 4**: 리뷰 수정 후 영향받는 테스트를 다시 실행한다.
- [ ] **Step 5**: PR 본문을 갱신(변경과 문서 갱신 요약)하고 ready for review로 전환한다. 문서는 Drive와 Evernote에 다시 올린다.

---

## 개정 1 (2026-11-30, 계획 리뷰 반영 — 각 태스크 본문보다 이 절이 우선한다)

**태스크별 적용 지도**(Gemini G-I1): 아래 태스크를 수행할 때는 본문과 함께 표시된 행을 반드시 읽는다.
- Task 2: I10, S-I7, S-I14, G-I2
- Task 3: I11, I17, I18
- Task 4: I1, I14, I15, I16
- Task 5: I9, I19, G-I5
- Task 6: I9, I18
- Task 7: I2, I3, S-I13, G-I6
- Task 8: I1, I2, I4, I13, I17, S-I6, G-I3, G-I9
- Task 10: I1, I13
- Task 11: I5, I17, S-I10, S-I11, G-I4
- Task 12: I7, I8, S-I15
- Task 13: I12, I18, S-I16, S-I17
- Task 14: I9, I21, G-I8
- Task 15: I6, I12, I13, S-I15, G-I3, G-I7
- Task 16: I7

| 리뷰 | 결정 |
|---|---|
| I1 | Task 4는 옛 `Faults`/`Targets`/`ChaosTarget`을 지우지 않는다. 새 SPI·`StackWiring`·새 `ChaosStack` 팩토리를 병존시킨다(옛 `forTarget(ChaosTarget)`·`faults()`는 어댑터로 유지). 옛 타입 삭제는 마지막 호출처가 이관되는 Task 8(시나리오)·Task 10(게이트) 끝에서 한다. 모든 태스크의 마지막 step에 `./gradlew compileTestJava` 통과를 포함한다. |
| I2 | `DependencyScenarios`·`GapReport` 삭제는 Task 8로 옮긴다. Task 7은 새 클래스만 만든다. |
| I3 | `FaultKind`(injector), `Domain`·`Wiring`·`Visibility`(config), `ScenarioId`(plan, 전체 필드)는 Task 1에서 만든다. Task 7은 최소형 `report/RunContext`와 `report/Journal`(인터페이스 + `JournalEntry`, no-op 기본)을 만들고, Task 8·9는 이를 확장한다. |
| I4 | Task 8에서 `junit-bom`을 5.12.2로 올리고(`allowZeroInvocations`), 전체 게이트 회귀를 확인한다. skip 기록은 `@MethodSource` 공급자에서 한다. |
| I5 | 근거 형식 검사는 `HttpProbe.Result.evidence`로 근거를 만드는 S1·S1b·S2·S3·S6의 PASS/RED 셀로 한정한다. verifyClean 검사는 실제 주입이 일어난 PASS/RED SPI 셀의 저널 행으로 한정한다. 저널 요약 존재 검사는 설정 `injectors` 이름만 대상으로 한다(`jdbc-side`·`docker-api` 제외). |
| I6 | `gate.yml`의 report job은 `workflow_dispatch` 외에 PR 라벨 `run-report`가 붙은 `pull_request`에서도 실행한다. REQ-052 증거는 라벨 run으로 확보한다. |
| I7 | dirty 정의는 `git status --porcelain --untracked-files=no`가 비지 않음이다(추적 파일 변경만). sibling의 untracked `.codegraph/`는 dirty가 아니다. 이 한계(untracked가 빌드 컨텍스트에 들어갈 수 있음)는 README에 적는다. Task 16 Step 1도 같은 정의를 쓴다. |
| I8 | petclinic clone은 Task 12 Step 0으로 옮긴다. `missing-source.yaml`은 존재하지 않는 dir 대상 1개와, 임시 git 저장소의 `docker-build` 대상 1개(`FROM alpine:3.20`, `test-run` 라벨, trap에서 rmi)로 구성한다. 계약 스크립트에 성공 대상 이미지 존재, `-Pchaos.targets` 필터, `build-images.sh authuser` 별칭·종료 코드 단계를 추가한다. |
| I9 | `HarnessSelfTest`는 `@Nested` 없이 (엔진 × 주입기 × FaultKind) 파라미터화 메서드 `faultSymptoms`와 `unsupportedFaultThrows`로 구성한다(매트릭스 이름 일치). `DocDriftTest`는 `[..]` 접미를 제거하고, `verifyGateCoverage`는 `Outer$Inner`를 `Outer`로 귀속시킨다. 2026-11-30 명세 매트릭스도 Task 14 스캔·정정 대상이다. |
| I10 | 실행 단위 키는 (target, injector, wiring, domain)이다. 같은 키의 runs 항목은 시나리오 합집합으로 병합한다(`defaults` 순서 + 추가분). K1/K2는 `RunUnit.scenarios`에서 빼고 `RunPlanner.kafkaChainUnits(cfg)`로 분리한다(실행 주체는 `KafkaChainScenarioTest`). S4·S6은 DB 단위의 `ScenarioRunner`가 실행한다. `RunPlannerTest`에 루트 설정 기준 petclinic 단위 목록을 기대값으로 넣는다. |
| I11 | `CellStoreTest#saveIsAtomic`: 기존 유효 파일을 두고, 직렬화 seam(`CellStore.save(Path, Writer factory)` 패키지 전용 오버로드)에 예외를 던지게 한다. 대상 바이트 불변, 임시 파일 잔존 0, 정상 경로의 임시 파일이 같은 디렉터리에 생김을 단언한다. |
| I12 | 계약 스크립트는 실행 전후에 세 경로의 체크섬(untracked 포함, `find … -type f | sort | xargs shasum`)을 비교한다. CI 단계는 `git status --porcelain -- docs/`가 비었는지로 확인한다. |
| I13 | `scripts/verify-no-leaks.sh`를 추가한다. `build/chaos/run-ids.txt`의 id마다 컨테이너·네트워크·이미지를 `label=test-run=<id>`로 조회해 0이 아니면 exit 1. Task 8·11·16·18의 검증과 `gate.yml`에서 실행한다. `run-ids.txt`는 Gradle 빌드 시작 시(`gradle.taskGraph.whenReady`, test/chaosReport가 그래프에 있을 때) 1회 비운다. |
| I14 | runs에서 `wiring: direct`인 도메인에 toxiproxy 타입 주입기를 쓰면 의미 검증 오류다(REQ-019 케이스 추가). |
| I15 | 통일: `ConfigLoader.load`, `HarnessConfig.StackConfig(String toxiproxyImage)`, `Defaults(int probeTimeoutSeconds)`, `ToxiproxyInjectorConfig()`. `Domain.dependency()`(INSTANCE는 예외)를 둔다. `ScenarioJudge`의 시그니처는 `sN(Result r, Result baseline)`이다. DocDriftTest 경로는 `src/test/java/com/chaos/docs/DocDriftTest.java`. `jarBuild`는 소스 dir에서 `sh -c`로 실행한다. |
| I16 | 식별자를 하나로 통일한다: `RunContext.current().runId()`(`yyyyMMdd-HHmmss-<4hex>`)를 산출물 디렉터리, 셀 출처, docker 라벨(`ChaosStack.RUN_ID`), `${chaos.run.id}`에 모두 쓴다. |
| I17 | Task 8·11의 공개 설정 검증 실행 뒤 `git checkout -- docs/reports docs/resilience-gap-report.md`와 `git clean -fd docs/injector-journal`로 되돌린다(커밋은 Task 16의 루트 실행분만). `VerifyReportCli`는 `meta.json`과 `cells.jsonl`이 모두 있는 디렉터리 중 최신을 고른다. `verifyReport.mustRunAfter renderReport`. 저널 요약 생성 주체는 `renderReport`다. |
| I18 | 누락된 수용기준 케이스를 각 테스트 목록에 추가한다: 중복 맵 키, `injectors` 미정의 참조, verify 없는 `verifyClean()`=UNVERIFIED, `supported(DB)=={DOWN_BLACKHOLE}`, 스택 close 호출 단언, chaosReport 마지막 단계와 renderReport 결과의 동일성, 게이트 뒤 `journal.jsonl`에 `source=selftest` 행 존재(계약 스크립트에서 grep). 모든 보조 JavaExec 태스크는 `dependsOn validateChaosConfig`(`migrateBaseline` 제외). |
| I19 | self-test의 주입기 축은 `cfg.injectors().keySet()`이다. 기대 증상은 `supported(DB)` 기준으로 계산한다. `validateChaosConfig`는 모든 주입기에 `validateForInfraOnly`를 적용한다. |
| I20 | Task 15의 draft PR은 CI 증거를 얻기 위한 예외다. ready 전환 전에 Task 18 게이트(리뷰·회귀·문서)를 통과한다. 외부 루프 E2E(공개 설정 리포트 실행, 계약 스크립트)를 Task 1 직후에 먼저 둘 수 없는 이유: 실행 대상인 설정·태스크 자체가 Task 1~3 산출물이다. 대신 각 E2E는 해당 태스크에서 먼저 red로 실행해 확인한다. |
| I21 | `STRICT_DUPLICATE_DETECTION`을 켜고 중복 키 케이스를 추가한다. 구현 수단(수동 바인더)은 Task 14에서 설계 5.2에 역전파한다. |
| Sonnet S-I6 | `chaosReport`는 `ignoreFailures`라 종료 코드로 red를 볼 수 없다. Task 8 Step 1의 red 확인은 JUnit XML(`build/test-results/chaosReport/*.xml`)의 failure/error 건수로 한다. |
| Sonnet S-I7 | `baseline-keys.txt`와 기준선 md 복사는 Task 2가 소유한다. 일회성 스크립트(`git show f2e996b:docs/resilience-gap-report.md`에 이관 규칙을 적용하는 awk)로 만들고 고정값을 눈으로 검토한다. |
| Sonnet S-I10 | `VerifyReportCli`는 `^\d{8}-\d{6}-[0-9a-f]{4}$` 디렉터리 중 `cells.jsonl`과 `meta.json`이 모두 있는 최신 것을 고른다. 잡파일·셀 없는 최신 디렉터리 케이스를 `ReportVerifierTest`에 둔다. |
| Sonnet S-I11 | verifyClean 검사: toxiproxy 주입기는 INACTIVE만 허용한다. UNVERIFIED는 verify가 없는 command 항목에만 허용한다. |
| Sonnet S-I13 | `ScenarioEnv`에 `void discard()`를 두고 `restoreFailureKeepsMeasuredAndInvalidatesRest`에서 호출을 단언한다. |
| Sonnet S-I14 | S4의 requiredFault는 LATENCY다. docker-pause 단위에는 S4가 계획되지 않는다(runs의 scenarios가 명시 목록). 명시 목록에서 미지원 FaultKind인 시나리오는 N/S 셀로 계획된다(S1·S2·S3·S5 → 추가 키 4개에 포함). |
| Sonnet S-I15 | `gate.yml`은 `defaults.run.working-directory: spring-chaos-harness`를 쓰고, artifact 경로에 접두사를 붙인다. petclinic 체크아웃은 `ref: main`이다. 설정에 `source.ref`를 두지 않으므로 detached HEAD는 불일치가 아니다. `mvnw package` 후 추적 파일이 dirty한지는 Task 12에서 확인한다(`target/`는 untracked). |
| Sonnet S-I16 | `BuildTaskTest`의 Unit 태그 단언과 `gateExpectedClasses` 도입을 Task 1로 당긴다. |
| Sonnet S-I17 | 계약 스크립트는 게이트 결과가 없으면 "gate results missing"으로 실패한다. 양성 대조(같은 태스크를 extraExpected 없이 실행하면 통과)를 둔다. |
| Gemini G-I1 | 본문 인라인 수정 대신 위 "태스크별 적용 지도"를 둔다. 이 계획은 인라인 실행(executing-plans)이고, 실행자가 태스크 착수 때 지도에 표시된 행을 읽는다. 서브에이전트 실행으로 바꾸면 브리프에 해당 행을 붙여 넣는다. |
| Gemini G-I2 | `RunPlanner.kafkaChainUnits(cfg) -> List<RunUnit>`이다(domain=KAFKA, scenarios=[K1,K2], injector=그 대상 KAFKA runs의 첫 주입기). `RunPlanner.cells(HarnessConfig) -> List<PlannedCell>`이 `plan(cfg)`와 `kafkaChainUnits(cfg)`를 합쳐 81셀을 낸다. `cells(List<RunUnit>)`은 내부 헬퍼다. |
| Gemini G-I3 | `scripts/verify-no-leaks.sh`는 Task 8이 만든다(Files·Step 추가). `gate.yml`의 누수 단계는 이 스크립트 실행으로 바꾼다. |
| Gemini G-I4 | I5·I17과 같은 결정(근거 검사 범위 한정, `verifyReport.mustRunAfter renderReport`). 본문 Task 11보다 우선한다. |
| Gemini G-I5 | `HarnessSelfTest`는 `PER_CLASS` 인스턴스 필드 `Map<DbKind, ChaosStack>`을 지연 기동해 캐시하고 `@AfterAll`에서 모두 close한다. 주입기마다 스택을 새로 띄우지 않는다(같은 infraOnly 스택에 주입기만 바꾼다. `onStackStarted`는 주입기 첫 사용 때 1회). |
| Gemini G-I6 | `s1/s2/s3/s6(Result r, Result baseline)`, `s4(PoolResult pr)`, `s5(boolean recovered)`. S1b는 `s1`을 쓴다. |
| Gemini G-I7 | tainted job은 시크릿이 있을 때 `actions/checkout`을 5회 실행한다(`repository: baekchangjoon/tainted-spring-<name>`, `token: ${{ secrets.TAINTED_READ_TOKEN }}`, `path: tainted-spring-<name>`). 그다음 `./gradlew buildImages test -Pchaos.strictImages=true`(루트 설정)를 실행한다. REQ-064는 연기 상태이므로 구현만 하고 검증은 하지 않는다. |
| Gemini G-I8 | `DocDriftTest`는 `build/chaos/gradle-tasks.txt`가 없으면(IDE 단독 실행) `build.gradle`에서 `tasks.register('<name>'`과 Gradle 기본 태스크 목록(`test`, `build`, `clean`, `dependencies`)으로 대체 집합을 만들고 경고를 출력한다. |
| Gemini G-I9 | Task 8 Step 3의 기대 셀 구성: toxiproxy·proxied DB 6(S1,S1b,S2,S3,S4,S5) + jdbc-side DB 1(S6) + docker-pause·proxied DB 5(S1,S1b,S2,S3,S5. S1b 외 N/S) + docker-pause·direct DB 1(S1b) + docker-api INSTANCE 4(I1~I4) = 17. |
| Sonnet S-I18 | jackson-bom 2.17.2는 `./gradlew dependencies`로 확인했다(wiremock 3.9.2의 databind 2.17.2와 일치). YAML 로드 단위 테스트가 정렬 오류를 조기에 잡는다. |
