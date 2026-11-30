# 2단계 도구 실측 비교 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 1단계 주입기 SPI 위에 새 주입기 5종(netem, pumba, chaosblade-net, chaosblade-jvm, cm4sb)과 Chaos Toolkit 실험을 붙여 petclinic DB 경로에서 같은 시나리오로 실측하고, 비교 매트릭스·사용 특이 사항·선택 가이드를 만든다.

**Architecture:** 새 도구는 Java 주입기가 아니라 command 주입기 설정 + `scripts/injectors/*.sh` 어댑터로 연결한다. command 주입기에 필수 메타(injectionPoint·unit·verifyMode), 서비스 기여(변형 이미지·env), prepare/cleanup 훅을 더하고, 비교 실행은 별도 셀 저장소(`compare-cells.json`)에 반복 측정(attempts)과 함께 쌓아 `renderComparison`이 매트릭스를 생성한다. 앱 내부 도구는 petclinic 변형 이미지(`-cm4sb`, `-cbjvm`)로만 넣는다.

**Tech Stack:** JDK 21 툴체인, Gradle 8.10.2, JUnit 5.12, Testcontainers 1.21.3, Jackson 2.17, WireMock 3.9.2, bash, Docker. 도구: netshoot v0.13, Pumba 1.6.0, ChaosBlade 1.8.2, CM4SB 4.0.0, Chaos Toolkit 1.21.4.

**Spec:** `docs/superpowers/specs/2026-11-30-tool-comparison-design.md`(개정 3) · 요구사항 `docs/superpowers/requirements/2026-11-30-tool-comparison-requirements.md`(REQ-065~106) · 결정 기록 `docs/tool-comparison/decisions.md`

## Global Constraints

- 모든 코드는 `src/test/java/com/chaos/**`(테스트 전용 프로젝트). 코드·식별자·커밋은 영어, 문서·주석 산문은 한국어.
- command 주입기 필수 필드: `injectionPoint`, `unit`, `verifyMode`(`independent`|`self-reported`), 모든 FaultKind(`CALL_ERROR` 포함) 명시.
- 셀 키 `injector|wiring|domain|service|scenarioId` 불변. 판정 프로브 타임아웃 불변: S0·S1·S1b·S3·S7 15초, S2 40초, S4 30초.
- 루트·공개 설정은 runs 불변, 루트 계획 81셀 불변(REQ-022). gap 저장소의 기존 셀 JSON 직렬화 불변.
- 보조 컨테이너 라벨: `test-run=<runId>`, `chaos.stack=<stackId>`, `chaos.helper=true`. 정리는 라벨·ID 한정, 무차별 정리 금지.
- 고정 버전·체크섬은 `scripts/tools.lock` 한 곳(REQ-084).
- 대상 앱 소스(petclinic, tainted)는 수정하지 않는다.
- 새 `Unit`·`HarnessSelfTest` 테스트 클래스는 만드는 태스크에서 `build.gradle` `gateExpectedClasses`에 추가한다(REQ-104).
- 각 수용 테스트 `@DisplayName("REQ-xxx: …")`.

## Review Focus

1. 하니스 루트 경로에 공백이 있을 때 어댑터 스크립트 실행 — Task 4 `CommandInjectorTest#relativeScriptResolvedAgainstRootWithSpaces`.
2. 장애가 걸리지 않은 상태에서 recover를 두 번 부름(원복 멱등성) — Task 10 `AdapterScriptTest#recoverIsIdempotent`(netem, 가짜 docker) + Task 12 self-test에서 recover 2회.
3. 반복 설정이 NS 시나리오에 걸린 경우(attempts 없이 NS 1개) — Task 7 `AttemptAggregationTest#nsSkipsAttempts`.
4. 비교 셀 저장소 파일이 아직 없는 첫 실행 — Task 8 `RunContextTest#createsCompareStoreOnFirstRun`.
5. 같은 JVM에서 스택 두 개가 연속으로 뜰 때 `stack.id` 충돌로 다른 스택 보조 컨테이너를 지우는 일 — Task 5 `HelperSweepSelfTest#byStackLabel`(A/B 분리)와 `StackVarsTest#stackIdUniquePerStack`.


## 개정 1 (계획 리뷰 반영, 2026-11-30) — 아래 항목이 각 태스크 본문보다 우선한다

리뷰: Claude Fable(21건), GPT 슬롯 대체 Claude Sonnet(19건), Gemini 슬롯(진행 중 → 결과가 오면 개정 2). ID 접두 F=Fable, S=Sonnet.

### 전역 규칙 추가
- **G-A 호환(F-I3, S-I1·I3·I11)**: 레코드에 컴포넌트를 더할 때 기존 시그니처의 호환 생성자를 남긴다(`CommandInjectorConfig`, `TargetConfig`, `RunConfig`, `RunUnit`, `JournalEntry`, `InjectorMeta`, `RunMeta`, `Cell`, `FaultCommandConfig`). SPI 인터페이스(`FaultInjector`, `StackSpec`, `StackContext`, `ScenarioEnv`)에 메서드를 더할 때는 default 구현으로 시작한다. **모든 태스크 끝에서 트리는 컴파일되고 `./gradlew test -Ptags=Unit`이 green이다.**
- **G-B 셸 호환(S-I15)**: 스크립트는 bash 3.2 문법(연관 배열·`${x,,}` 금지), sha256은 `sha256sum`이 없으면 `shasum -a 256`, GNU 전용 플래그(`timeout`, `date -d`, `sed -i` 무인자) 금지. JSON 파싱은 `python3 -c`(jq 미사용). macOS·Linux 둘 다에서 `AdapterScriptTest`·계약 스크립트가 돈다.
- **G-C 증거 기록**: "ledger"는 `.superpowers/sdd/2026-11-30-tool-comparison/progress.md`(executing-plans 워크스페이스).

### 태스크 순서 변경
- **JournalEntry 확장을 Task 1로 당김(F-I1, S-I2)**: Task 1에 `JournalEntry`에 `domain, wiring, attempt, verifyMode, stackId`(모두 nullable) 추가 + 12-인자 호환 생성자. `InjectorMeta`에 `unit, verifyMode` 추가 + 호환 생성자, `ChaosStack:139` 기록부가 `injector.unit()`·`verifyMode()`를 넘긴다(F-I7). Task 7은 값을 채우는 로직만.
- **CtkConditions를 Task 8에서 완성(F-I2, S-I16)**: Task 8 Create에 `ctk/CtkConditions.java`(`applies`, `recordSkip`)와 `ctk/CtkConditionsTest.java`(applies·skip 둘 다). Task 13은 Modify만.
- **Task 5b 신설 — 외부 루프 먼저(F-I13)**: Task 5 직후에 `ServiceInjectorSelfTest`, `ServiceSelfTestTag`, `serviceSelfTest` Gradle 태스크, 계약 스크립트의 "기본 test에서 0건" 단계를 만든다. 이 시점에는 비교 설정이 없으므로 테스트용 최소 설정(`src/test/resources/service-selftest-netem.yaml`: petclinic + `netem` 하나)으로 red를 확인한다. Task 10·11이 이를 green으로 만든다. Task 12는 "전 주입기 green 확인 + 매트릭스 갱신"으로 축소.

### 인터페이스 확정
- **서비스 env 치환 주체(F-I5, S-I4)**: (A)안. `CommandInjector.customize`는 원문 env를 `StackSpec.serviceEnvAll`로 넘기고, `ChaosStack.newServiceContainer`가 `ServiceEnv.compute(target.env(), target.profile(), contribution)`로 치환·병합한다. `StackContext.targetProfile()`은 만들지 않는다. Task 5 테스트 `ChaosStackEnvTest`(@Unit, `ChaosStack.serviceEnvFor(target, spec)` 정적 함수)로 병합 결과를 단언.
- **verifyCleanExpect(F-I12, S-I5)**: `FaultCommandConfig`에 선택 필드 `verifyCleanExpect`. 지정 시 `verifyClean`은 status 출력이 이 값과 정확히 같아야 INACTIVE, 그 밖(`mismatch`, `active`)은 ACTIVE. Task 2(바인딩)·Task 4(`CommandInjectorTest#mismatchIsNotClean`). 비교 설정의 cm4sb·chaosblade-jvm·netem·pumba·chaosblade-net 모두 `verifyExpect: active`, `verifyCleanExpect: clean`.
- **cleanup 무맥락(S-I6)**: `onStackStarted`가 불리지 않았으면(ctx null) cleanup은 실행하지 않고 경고만(`CommandInjectorTest#cleanupWithoutStackStartedDoesNotThrow`). 보조 컨테이너는 스윕이 처리.
- **prepare/cleanup 저널 재료(F-I14)**: `Injectors.create(name, cfg)`가 `RunContext.current()`를 넘기고(runId·harnessSha·journal), `StackContext.targetName()`(서비스 없으면 null)을 추가한다. 행에 `stackId`를 싣는다. cleanup 행은 의존성당 최종 결과 1행.
- **shutdown hook(S-I8, F-I20)**: `RunContext.newCurrent()`에서 1회만 등록하고, 본문은 Docker 미가용이면 아무것도 하지 않는다. `RunContextTest#ofRegistersNoHook`.
- **strict 게이트 위치(F-I6, S-I9)**: `ChaosStack.start()` 첫 줄에서 `StrictImageGate.check(target, variantOrNull, root, strict, freshnessFn)`. `freshnessFn`은 `BiFunction<TargetConfig,String,ImageFreshness.Report>`(기본 실제 검사). 모든 스택 경로(ScenarioClassSupport, ServiceInjectorSelfTest, CTK)가 지난다. `StrictImageGateTest`는 가짜 freshnessFn으로 stale+strict → 예외, strict 아님 → 경고.
- **스윕 매칭(S-I10)**: Pumba 보조 컨테이너는 `HostConfig.NetworkMode == container:<스택 컨테이너 ID>`로 1차 매칭하고 이미지는 보조 필터로만 쓴다(이미지 이름은 lock 값에서 `@sha256` 앞 부분으로 비교). `ToolsLock.pumbaTcImage(Path root)`로 통일(F-I21b).
- **stackId(S-I13, F-I16)**: `StackVars.newStackId()` = `runId` 끝 4자 + JVM 내 카운터(3자리) + 무작위 4 hex. 테스트는 형식과 연속 2회 상이를 단언.
- **attempts 규칙(F-I8, S-I19)**: `ScenarioClassSupport.runSpi`가 `config().report().isCompare()`를 넘긴다(Task 7 Files에 추가). 비교 저장소에서는 S0 포함 모든 셀이 attempts ≥1. gap 저장소 설정에 `repeat` 값 >1이 있으면 **로더가 거부**한다(`HarnessConfigTest#repeatRequiresCompareStore`, 요구사항·설계에 역전파). 테스트 `ScenarioRunnerTest#attemptsAlwaysForCompareStore`.
- **K2 저널(F-I4)**: Task 7 Files에 `KafkaChainScenarioTest.java` 추가(K2 행에 domain=KAFKA, wiring, attempt=1, verifyMode). `recordInjection(ctx, injector, target, s, kind, injectMs, recoverMs, va, vc, error, Dependency dep, Wiring wiring, int attempt)`로 바꾸고 기존 시그니처는 호환 오버로드(attempt=1, dep·wiring=null). Task 8 `ReportVerifierTest#k2RowMatches`.
- **compareReport 설정 누락(F-I9)**: `gradle.taskGraph.whenReady`에서 그래프에 `compareReport`가 있고 `chaos.config` 속성이 없으면 즉시 `GradleException("compareReport 는 -Pchaos.config 가 필요하다")`. 계약 단계는 이 문구 grep + docs 체크섬 불변 + `build/chaos`에 새 실행 디렉터리 없음.
- **fetch-tools 출력 경로(F-I10)**: `TOOLS_DIR`(기본 `build/tools`). 계약 단계는 `TOOLS_DIR=build/contract/tools`만 쓰고 실제 `build/tools` 전후 불변을 단언. 요구사항 REQ-085 설명에 역전파.
- **CtkContainers(F-I11)**: `create(Network net, Path experimentsDir, String experimentFile, String image, String runId)`. 명령 `chaos --log-file /out/chaostoolkit.log run --rollback-strategy always --journal-path /out/journal.json /w/<file>`, `/out`은 컨테이너 안 쓰기 가능 경로, 종료 후 `copyFileFromContainer`로 `build/chaos/<runId>/ctk/<실험>/`에 복사. 이미지는 `ToolsLock`의 `ctk.image`.
- **ComparisonRenderer 타입(S-I14, F-I21e)**: `record InjectorInfo(String name, String tool, String version, InjectionPoint point, String unit, VerifyMode mode, Set<FaultKind> supported, Wiring wiring)`. tool·version은 설정 주입기의 새 선택 필드 `tool`·`toolVersion`(command 주입기; toxiproxy는 `Toxiproxy`·설정 stack 이미지 태그). 고아 사본 삭제는 `RenderComparisonCli` 책임, 렌더러는 순수.
- **서비스 self-test 구성(F-I18, S-I17)**: service 주입기의 self-test 배선은 DB direct 고정. 주입기당 스택 1개를 테스트 스레드의 try-with-resources로 띄우고 종류를 차례로 돈다. `assertTimeoutPreemptively(150s)`는 inject~baseline 복귀 구간에만. 예상 소요: 서비스 self-test ≈ 5스택 × 2분 + 13종류 × 1.5분 ≈ 30분, compareReport ≈ 7단위 × 2분 + 시나리오(반복 포함) ≈ 60분 → compare.yml `timeout-minutes: 180`, `concurrency: compare-${{ github.ref }}`.
- **ToolsLockTest 단언력(F-I16)**: Dockerfile별 최소 검출 수(cm4sb 4, cbjvm 2[arm64·amd64 sha] + 1[temurin 다이제스트]). 어댑터 스크립트는 리터럴 다이제스트 0개이고 `lib.sh`의 lock 읽기를 쓴다. `recoverIsIdempotent`에 음성 대조(가짜 docker가 "Cannot connect to the Docker daemon"이면 recover non-zero).
- **체크섬 출처(F-I19)**: 공식 URL에서 새로 받아 계산한다 — ChaosBlade `https://github.com/chaosblade-io/chaosblade/releases/download/v1.8.2/chaosblade-1.8.2-linux_{arm64,amd64}.tar.gz`(+`checksums.txt` 대조), jar는 `https://repo1.maven.org/maven2/<group path>/<artifact>/<ver>/<artifact>-<ver>.jar`, 이미지 다이제스트는 `docker buildx imagetools inspect <ref>`. spike 축약값과 접두 대조, 불일치는 decisions.md에.
- **cm4sb.sh 사용법(F-I21c)**: `latency <svc> <port> <ms>`, `error <svc> <port>`, `recover <svc> <port>`, `status <svc> <port> <latency|error> [ms]`.
- **셀 키 정규식(F-I21d)**: `(proxied|direct|n/a)`.

### 테스트 보강·이동
- `#nsSkipsAttempts` → `ScenarioRunnerTest`(F-I15). `#gapStoreJsonUnchanged` → `CellStoreTest`, 커밋된 `docs/reports/gap-cells.json` load→save 바이트 동일.
- Task 2에 `HarnessConfigTest#substitutionRules` 갱신(S-I12, F-I17), Task 1 Files에 기존 `HarnessConfigTest`·`CommandInjectorTest`·`ScenarioRunnerTest` 픽스처 갱신(S-I7). `ToxiproxyInjector.inject`는 미지원 검사를 `proxy(dep)` 앞에.
- Task 6에 `ScenarioJudgeTest#s0NoResponseIsRed`, `GapReportTest`·`ReportRenderer`의 S0·S7 표시 확인(S-I12, F-I17).
- Task 7 `repeatWritesOneRowPerAttempt`에 `verifyMode` 단언(F-I7).
- Task 8 `ReportVerifierTest#verifyCleanActiveRowIsViolation`(REQ-081), `RunMetaIoTest#missingCellStoreTreatedAsGap`(S-I11, F-I20).
- Task 12(축소본)에 REQ-088 지터 없음, REQ-089 사이드카 생성·잔존 없음 단언(F-I17).
- Task 13 `CtkExperimentScenarioTest`가 실행 전후 비교 저장소 셀 수 동일 단언(F-I17).
- Task 16 Step 1에 "cm4sb·chaosblade-jvm 셀 imageId == 변형 이미지 ID" 확인(F-I17). Task 17 REQ-105 수동 체크리스트를 `docs/tool-comparison/selection-guide.md` 끝 "검토 체크리스트"로 남김.
- Task 2에서 README의 `type: command` 예시를 새 필수 필드로 최소 갱신(F-I21h).
- Task 13 Step 4 참조 정정: E2E는 Task 16(S-I16).
- Task 18: PR 생성 후 라벨 run URL을 요구사항 매트릭스에 적는 docs 전용 커밋을 명시 단계로(S-I18). 이 커밋은 DocDriftTest만 재확인.

## 개정 2 (Gemini 슬롯 대체 리뷰 8건 반영, 2026-11-30) — 개정 1보다 우선

- **attempts·NS 규칙(I1)**: 비교 저장소의 **측정 셀**(PASS/RED/INVALID/NA, S0 포함)은 attempts ≥1, **NS 셀은 attempts 없음**. Task 8 검사 ③은 NS를 제외한다. `runS0()`은 비교 저장소에서 attempts 1개를 직접 기록한다(`ScenarioRunnerTest#attemptsAlwaysForCompareStore`에 S0 단언). S0은 `viaSpi()==false`이므로 Task 6에서 `grep viaSpi` 소비처(RunPlanner, JournalSummary, ScenarioClassSupport.fillMissing, ScenarioRunner.run, ReportVerifier)를 점검해 S0이 "주입 없음·단위 주입기 셀"로 처리되는지 확인한다(I4).
- **Task 5b 정식화(I2)** — **REQ-IDs:** REQ-086, REQ-073. Files: Create `selftest/ServiceInjectorSelfTest.java`, `support/ServiceSelfTestTag.java`, `src/test/resources/service-selftest-netem.yaml`; Modify `build.gradle`(`serviceSelfTest` Test 태스크: `includeTags('ServiceSelfTest')`, `resetRunIds`, chaosSysProps·dockerEnv·api.version), `scripts/verify-build-contracts.sh`(게이트 결과 XML에 `ServiceInjectorSelfTest` testcase 0건). 완료 조건: 기본 `test`에서 0건(계약 단계 PASS), `./gradlew serviceSelfTest -Pchaos.config=src/test/resources/service-selftest-netem.yaml`이 어댑터 부재로 **red**임을 확인해 ledger에 기록. Task 12의 Files Create/Modify는 삭제 — Task 12는 전 주입기 green 확인, REQ-088·089 단언 보강, 매트릭스 갱신만.
- **pumba tc 이미지 교체 책임(I3)**: Task 9 Files에 `support/ChaosStack.java` Modify 추가. `ChaosStack.pumbaTcImage()`는 `ToolsLock.pumbaTcImage(ConfigLoader.rootDir())`를 부른다. `ToolsLockTest#sweepUsesLockedTcImage`(스윕 이미지 저장소 == lock `pumba.tcImage` 저장소).
- **DocDrift 위치(I5)**: Task 14의 "DocDrift 대상은 Task 16"은 **Task 17**. 경로는 `src/test/java/com/chaos/docs/DocDriftTest.java`. Task 16 Step 4에서 matrix.md 생성 직후 `DocDriftTest#matrixMatchesRender`를 먼저 돌린다.
- **shutdown hook(I6)**: `HelperSweeper.sweepRunHelpers`는 Docker 미가용 시 예외를 삼키고 즉시 반환한다(구현됨: `RuntimeException | Error` catch). 별도 테스트는 두지 않는다 — Ruling으로 ledger에 기록.
- **Task 4 시그니처(I7)**: 구현된 형태가 정답 — `CommandInjector(String, CommandInjectorConfig, Path outDir, Path harnessRoot, RunContext run)`, 테스트는 `RunContext.of(...)`.
- **CTK 전제(I8)**: ChaosStack은 Toxiproxy에 네트워크 별칭 `toxiproxy`를 이미 단다(`ChaosStack.start`). CTK `/out`은 `withTmpFs(Map.of("/out", "rw"))`로 쓰기 가능하게 하고 종료 전 `copyFileFromContainer`로 꺼낸다 — 종료 후에는 tmpfs가 사라지므로 `chaos run` 완료를 로그로 기다린 뒤 복사하고 컨테이너를 멈춘다.

## 완료 정의(F-I13)

1. 요구사항명세 커버리지 대상 41개 REQ 전부 🟢(각 행의 테스트명이 실제 통과 테스트와 일치), 개정된 1단계 REQ도 green.
2. `./gradlew buildImages test`(공개·루트) + `scripts/verify-build-contracts.sh` green, 각 Gradle 호출 뒤 `scripts/verify-no-leaks.sh` 누수 0.
3. `./gradlew fetchTools buildImages serviceSelfTest compareReport -Pchaos.config=config/compare-petclinic.yaml -Pchaos.strictImages=true` exit 0, gap 산출물 체크섬 불변.
4. PR 라벨 `run-compare` compare job green.
5. 스펙 준수 리뷰·코드 품질 리뷰 지적 전부 처리, 문서(usage-notes, selection-guide, README) 갱신·업로드.


---

### Task 1: CALL_ERROR 종류와 SPI 메타 메서드

**REQ-IDs:** REQ-066, REQ-065

**Files:**
- Modify: `injector/FaultKind.java`, `injector/FaultInjector.java`, `injector/FaultSpec.java`, `injector/ToxiproxyInjector.java`, `selftest/HarnessSelfTest.java`, `chaos-harness.yaml`, `config/ci-public.yaml`
- Create: `injector/VerifyMode.java`, `injector/ToxiproxyInjectorTest.java`

**Interfaces:**
- Produces: `enum FaultKind { …, CALL_ERROR }`; `enum VerifyMode { INDEPENDENT, SELF_REPORTED }`(YAML 값 `independent`/`self-reported`, `fromYaml(String)`); `FaultInjector.unit(): String`(default `"unspecified"`), `FaultInjector.verifyMode(): VerifyMode`(default `INDEPENDENT`), `FaultInjector.prepareFailure(): Optional<String>`(default empty); `FaultSpec.callError(Dependency)`.

- [ ] **Step 1: 실패 테스트** `ToxiproxyInjectorTest`(@Unit):
  - `callErrorUnsupported`: `new ToxiproxyInjector("toxiproxy").supported(Dependency.DB)`에 `CALL_ERROR` 없음; `inject(FaultSpec.callError(DB))` → `UnsupportedFaultException`(onStackStarted 전에도 미지원 판정이 먼저).
  - `unitAndVerifyMode`: `unit()`=`"TCP 스트림(프록시)"`, `verifyMode()`=`INDEPENDENT`.
  - `HarnessConfigTest#callErrorMustBeDeclared`: CALL_ERROR 없는 command 주입기 YAML → `ConfigException` 경로 `injectors.x.faults.CALL_ERROR`.
- [ ] **Step 2:** `./gradlew test --tests 'com.chaos.injector.ToxiproxyInjectorTest' --tests 'com.chaos.config.HarnessConfigTest'` → 컴파일 실패/FAIL.
- [ ] **Step 3:** enum·SPI default 메서드 추가, Toxiproxy `supported()` = 기존 6종(`EnumSet.complementOf(EnumSet.of(CALL_ERROR))`), `unit()`/`verifyMode()` 고정값. `HarnessSelfTest.spec()`에 `CALL_ERROR -> FaultSpec.callError(DB)` 분기(unsupported 케이스용). 루트·공개 설정 `docker-pause`에 `CALL_ERROR: unsupported` 추가(Task 2의 필수 필드는 Task 2에서).
- [ ] **Step 4:** 위 테스트 PASS, `./gradlew test -Ptags=Unit` PASS.
- [ ] **Step 5:** `gateExpectedClasses`에 `com.chaos.injector.ToxiproxyInjectorTest` 추가 후 커밋 `feat: CALL_ERROR fault kind and injector unit/verifyMode SPI defaults`.

### Task 2: command 주입기·대상·실행·report 설정 바인딩과 검증

**REQ-IDs:** REQ-065, REQ-067, REQ-068, REQ-069, REQ-071, REQ-074, REQ-075

**Files:**
- Modify: `config/CommandInjectorConfig.java`, `config/TargetConfig.java`, `config/RunConfig.java`, `config/HarnessConfig.java`, `config/ConfigLoader.java`, `config/Substitution.java`, `plan/RunUnit.java`, `plan/RunPlanner.java`, `selftest/HarnessSelfTest.java`, `chaos-harness.yaml`, `config/ci-public.yaml`, `config/HarnessConfigTest.java`, `plan/RunPlannerTest.java`
- Create: `config/HookConfig.java`, `config/ServiceContribution.java`, `config/VariantConfig.java`, `config/ReportConfig.java`, `config/SelfTestMode.java`, `selftest/SelfTestEnumeration.java`, `selftest/SelfTestEnumerationTest.java`

**Interfaces:**
- Produces:
  - `record CommandInjectorConfig(Map<FaultKind, Optional<FaultCommandConfig>> faults, InjectionPoint injectionPoint, String unit, VerifyMode verifyMode, SelfTestMode selfTest, String selfTestTarget /*nullable*/, int hookTimeoutSeconds /*기본 120*/, ServiceContribution service /*nullable*/, HookConfig prepare /*nullable*/, HookConfig cleanup /*nullable*/)`
  - `enum SelfTestMode { INFRA, SERVICE }`; `record HookConfig(Scope scope, List<String> argv) { enum Scope { STACK, DEPENDENCY } }`
  - `record ServiceContribution(String imageVariant /*nullable*/, Map<String,String> env)`
  - `record VariantConfig(String dockerfile)`; `TargetConfig`에 `Map<String, VariantConfig> variants`(빈 맵 기본) 컴포넌트 추가
  - `RunConfig`에 `Map<ScenarioId, Integer> repeat`; `RunUnit`에 `Map<ScenarioId, Integer> repeat` + `int repeatOf(ScenarioId)`(없으면 1)
  - `record ReportConfig(String cellStore, boolean gapReport, boolean keepJournals) { static ReportConfig DEFAULT = ("docs/reports/gap-cells.json", true, false); boolean isCompare() }`; `HarnessConfig.report()`
  - `SelfTestEnumeration.infraInjectors(HarnessConfig): List<String>`, `serviceInjectors(HarnessConfig): List<String>`
  - `Substitution`: `ARGV_VARS`에 `service.port`, `stack.id`; `ENV_VARS = {target.profile}`; `chaosEnvVars(String, Map)`.

- [ ] **Step 1: 실패 테스트**(`HarnessConfigTest`, @Unit, 텍스트 블록 픽스처):
  - `commandInjectorRequiresPointUnitVerifyMode`: 셋 각각 누락 → 경로 `injectors.x.injectionPoint|unit|verifyMode`; `injectionPoint: FOO` → 메시지에 허용값 목록.
  - `serviceVarsOnlyForServiceSelfTest`: selfTest 생략 + argv `${chaos.service.port}` → 오류; `selfTest: service` → 성공; `selfTest: other` → 허용값 오류.
  - `imageVariantMustExist`: run의 대상에 `variants.cm4sb` 없음 + `service.imageVariant: cm4sb` → 오류 메시지에 `runs[0]`과 주입기 이름.
  - `selfTestTargetMustExist`: `selfTest: service`, `selfTestTarget` 없음, public 대상 없음 → `injectors.x.selfTestTarget`; 지정 대상이 변형 미선언 → 같은 경로.
  - `serviceEnvRejectsArgvVars`: `service.env` 값 `${chaos.dep.port}` → 오류.
  - `hookScopeVars`: `prepare: {scope: stack, argv: [x, "${chaos.dep.port}"]}` → 오류; `scope: dependency`면 성공.
  - `repeatValidation`: `{S2: 0}`, `{S2: 6}`, 단위 시나리오가 아닌 `{S6: 2}`(scenarios: [S2]) → `runs[0].repeat.S2|S6`.
  - `reportDefaultsAndCompare`: `report` 없음 → `ReportConfig.DEFAULT`; 비교 값 바인딩, 알 수 없는 키 거부.
  - `RunPlannerTest#repeatPerScenarioMergedByMax`: 두 runs 항목 `{S2:2}`,`{S2:3}` 병합 → `repeatOf(S2)==3`, `repeatOf(S1)==1`.
  - `SelfTestEnumerationTest#infraAndServiceSplit`: 섞인 설정 → 각 목록이 서로 배타.
- [ ] **Step 2:** 해당 테스트 실행 → FAIL.
- [ ] **Step 3:** 로더 구현. 기존 `validate()`의 전역 `validateForInfraOnly`는 `selfTest == INFRA`인 주입기에만 적용하고 `service.port`도 검사. 훅 argv 변수 검증은 scope별 화이트리스트. `HarnessSelfTest`의 케이스 열거를 `SelfTestEnumeration.infraInjectors`로 교체. 루트·공개 설정 `docker-pause`에 `injectionPoint: CONTAINER_RUNTIME`, `unit: "컨테이너 전체 정지(docker pause)"`, `verifyMode: independent` 추가.
- [ ] **Step 4:** `./gradlew test -Ptags=Unit` PASS(기존 `RunPlannerTest#rootConfigReproducesBaselineScope` 81셀 포함).
- [ ] **Step 5:** `gateExpectedClasses`에 `com.chaos.selftest.SelfTestEnumerationTest` 추가, 커밋 `feat(config): command injector metadata, service contribution, hooks, variants, repeat, report config`.

### Task 3: 순수 함수 — 변형 이미지 이름, 스택 변수, 서비스 env

**REQ-IDs:** REQ-068, REQ-069, REQ-070

**Files:**
- Create: `support/VariantImages.java`, `support/StackVars.java`, `support/ServiceEnv.java`, `support/VariantImagesTest.java`, `support/StackVarsTest.java`, `support/ServiceEnvTest.java`

**Interfaces:**
- Produces: `VariantImages.resolve(String baseImage, String variant): String`; `StackVars.compute(Dependency dep, String depContainerId, String depHost, int depPort, String serviceContainerId /*nullable*/, Integer servicePort /*nullable*/, String runId, String stackId): Map<String,String>`; `StackVars.newStackId(): String`(8자 hex, 호출마다 다름); `ServiceEnv.compute(Map<String,String> targetEnv, String targetProfile, ServiceContribution c): Map<String,String>`(대상 env 뒤에 기여 env, `${chaos.target.profile}` 치환).

- [ ] **Step 1: 실패 테스트**(@Unit):
  - `VariantImagesTest#resolve`: `("chaos-petclinic:local","cm4sb")`→`chaos-petclinic-cm4sb:local`; `("ghcr.io/x/app:1.2","cbjvm")`→`ghcr.io/x/app-cbjvm:1.2`; 태그 없음 `("app","v")`→`app-v`.
  - `StackVarsTest#servicePortAndStackId`: 서비스 있을 때 `service.port=8080`, `stack.id` 포함; 서비스 null이면 `service.*` 키 없음. `#stackIdUniquePerStack`: `newStackId()` 1000회 중복 없음.
  - `ServiceEnvTest#overridesTargetEnvAndSubstitutesProfile`: 대상 `{SPRING_PROFILES_ACTIVE: docker}`, 프로필 `mysql`, 기여 `{SPRING_PROFILES_ACTIVE: "${chaos.target.profile},chaos-monkey"}` → `mysql,chaos-monkey`.
- [ ] **Step 2:** FAIL 확인. **Step 3:** 구현. **Step 4:** PASS.
- [ ] **Step 5:** 세 클래스 `gateExpectedClasses` 추가, 커밋 `feat(support): pure helpers for variant image, stack vars, service env`.

### Task 4: CommandInjector — 메타, 서비스 기여, prepare/cleanup, 스크립트 경로

**REQ-IDs:** REQ-065, REQ-070, REQ-071, REQ-072

**Files:**
- Modify: `injector/CommandInjector.java`, `injector/StackSpec.java`, `injector/StackContext.java`, `injector/Injectors.java`, `report/Journal.java`(Task 7과 공유 — 여기서는 `source` 값과 생성 헬퍼만), `injector/CommandInjectorTest.java`, `selftest/SidecarProbeInjector.java`(새 SPI 메서드 컴파일)

**Interfaces:**
- Consumes: Task 2 `CommandInjectorConfig`, `HookConfig`; Task 3 `ServiceEnv`.
- Produces: `StackSpec.serviceImageVariant(String name)`, `StackSpec.serviceEnvAll(Map<String,String>)`(기존 `serviceEnv` 재사용 가능); `StackContext.dependencies(): Set<Dependency>`, `StackContext.stackId(): String`, `StackContext.targetProfile(): String`(서비스 없으면 null); `CommandInjector(String name, CommandInjectorConfig c, Path cmdOutDir, Path harnessRoot, Journal journal)`; `prepareFailure()` 구현; 저널 행 `source` 값 `"prepare"`/`"cleanup"`.

- [ ] **Step 1: 실패 테스트**(`CommandInjectorTest`, 임시 디렉터리의 실행 스크립트 픽스처, 가짜 `StackContext`):
  - `injectionPointAndVerifyModeFromConfig`: 설정 `IN_PROCESS`/`self-reported` → 메서드 반환값.
  - `relativeScriptResolvedAgainstRoot` + `relativeScriptResolvedAgainstRootWithSpaces`: 루트 `…/root dir/`의 `scripts/injectors/x.sh`가 inject 때 실행됨(마커 파일), JVM cwd와 다름.
  - `prepareScopes`: stack 범위 1회; dependency 범위 의존성 [DB, REDIS] → 2회, 저널 `source=prepare` 행 2개(domain 기록, `injectMs` ≥ 0, kind·scenarioId null).
  - `prepareFailureRecordedNotThrown`: prepare가 exit 3 → `onStackStarted`가 예외 없이 끝나고 `prepareFailure()`에 사유.
  - `prepareTimeoutKillsDescendants`: `hookTimeoutSeconds=2`, 스크립트가 `sleep 60 &` 후 대기 → 준비 실패, 자손 PID가 5초 안에 죽음(Awaitility).
  - `cleanupPerDependencyRetriesNeverThrows`: 항상 실패하는 cleanup → 의존성마다 2회(재시도) 실행, `close()` 예외 없음, error 담긴 `source=cleanup` 행.
  - `customizeContributesVariantAndEnv`: 가짜 `StackSpec`에 `serviceImageVariant("cm4sb")`와 env가 기록됨.
- [ ] **Step 2:** FAIL 확인.
- [ ] **Step 3:** 구현. argv[0]에 `/`가 있고 절대경로가 아니면 `harnessRoot.resolve`. prepare는 `onStackStarted`에서 실행하고 예외를 삼켜 `prepareFailure`로 보관. cleanup은 `close()`에서 prepare와 같은 scope로(`ctx.dependencies()`), 재시도 1회. `Injectors.create`는 루트(`ConfigLoader`가 아는 harness root)와 `RunContext.current().journal()`을 넘긴다.
- [ ] **Step 4:** `./gradlew test --tests 'com.chaos.injector.CommandInjectorTest'` PASS, `-Ptags=Unit` PASS.
- [ ] **Step 5:** 커밋 `feat(injector): command injector metadata, service contribution, prepare/cleanup hooks`.

### Task 5: ChaosStack — 변형 이미지·별칭·변수·스윕·strict 검사

**REQ-IDs:** REQ-068, REQ-070, REQ-073, REQ-083

**Files:**
- Modify: `support/ChaosStack.java`, `report/RunContext.java`(shutdown hook 등록), `scenario/ScenarioClassSupport.java`, `ServicePreconditionTest.java`, `image/ImageFreshness.java`
- Create: `support/HelperSweeper.java`, `support/HelperSweepSelfTest.java`(@HarnessSelfTestTag), `image/StrictImageGate.java`, `image/StrictImageGateTest.java`(@Unit)

**Interfaces:**
- Consumes: Task 3 helpers, Task 4 `StackSpec`/`StackContext` 확장.
- Produces: `HelperSweeper.sweep(String stackId, Collection<String> stackContainerIds, String tcImage)`(not-found 무시), `HelperSweeper.sweepRunHelpers(String runId)`(shutdown hook 본문); `ChaosStack.serviceImage(): String`(해석된 이미지 이름); 서비스 컨테이너 네트워크 별칭 `service`; `StrictImageGate.check(TargetConfig t, String imageActuallyUsed, Path root, boolean strict)`(변형이면 변형 검사); `ImageFreshness.checkVariant(TargetConfig t, String variant, Path root): Report`(새 사유 `"기본 이미지 바뀜"`).

- [ ] **Step 1: 실패 테스트**:
  - `HelperSweepSelfTest#byStackLabel`: alpine 2개(`chaos.stack=A`, `chaos.stack=B`, 둘 다 `test-run=<runId>`) → `sweep("A", [], "none")` 후 A만 없음, B는 테스트 정리.
  - `#tcImageByNetworkMode`: 컨테이너 X, Y(alpine sleep); 라벨 없는 alpine `--net container:X`와 `--net container:Y`(이 둘은 `docker run` CLI로 생성하고 이름 기록) → `sweep("Z", [X], "alpine:3.20")` 후 X 쪽만 제거. Y 쪽은 테스트 finally에서 이름으로 제거.
  - `#shutdownCleanup`: `test-run=<runId>`·`chaos.helper=true` 컨테이너 → `sweepRunHelpers(runId)` 후 없음.
  - `StrictImageGateTest#strictPropagatedAndEnforcedBeforeStart`: 가짜 Freshness 결과 stale + strict → 예외, strict 아님 → 경고만; `ScenarioClassSupport.execute`가 `stack.start()` 전에 gate를 호출함(가짜 스택 팩토리로 호출 순서 기록).
  - `ImageFreshnessTest#variantStaleWhenBaseChanged`(@HarnessSelfTest, 기존 클래스): 임시 이미지에 `chaos.base.id=sha256:dead` 라벨 → 사유 `"기본 이미지 바뀜"`.
- [ ] **Step 2:** FAIL 확인.
- [ ] **Step 3:** `ChaosStack`: `SpecImpl.serviceImageVariant`로 받은 변형을 `VariantImages.resolve`로 해석해 서비스 이미지로 사용; 서비스에 `withNetworkAliases("service")`; `context().vars()`를 `StackVars.compute`로; `dependencies()`·`stackId()`(스택마다 `StackVars.newStackId()`)·`targetProfile()`; `close()` 순서 = 주입기 close → 스택 컨테이너 ID 수집 → `HelperSweeper.sweep(stackId, ids, ToolsLock.pumbaTcImage())`(Task 9 전에는 상수 문자열 `"ghcr.io/alexei-led/pumba-alpine-nettools"`, Task 9에서 lock 조회로 교체) → 기존 정리. `RunContext` 생성 시 `Runtime.addShutdownHook`(`sweepRunHelpers`). `ServicePreconditionTest`는 대상 변형도 `checkVariant`로 검사.
- [ ] **Step 4:** `./gradlew test --tests '*HelperSweepSelfTest' --tests '*StrictImageGateTest' --tests '*ImageFreshnessTest'` PASS, 전체 게이트(`./gradlew buildImages test -Pchaos.config=config/ci-public.yaml`) PASS + `scripts/verify-no-leaks.sh` 누수 0.
- [ ] **Step 5:** `gateExpectedClasses`에 `HelperSweepSelfTest`, `StrictImageGateTest` 추가, 커밋 `feat(stack): variant service image, service alias, helper sweep, strict image gate`.

### Task 6: 시나리오 S0·S7

**REQ-IDs:** REQ-076, REQ-077, REQ-078

**Files:**
- Modify: `plan/ScenarioId.java`, `plan/RunPlanner.java`, `scenario/ScenarioJudge.java`, `scenario/ScenarioRunner.java`, `report/ReportVerifier.java`, 테스트 `ScenarioJudgeTest`, `ScenarioRunnerTest`, `RunPlannerTest`, `ReportVerifierTest`

**Interfaces:**
- Produces: `ScenarioId.S0("S0","S0 no-fault",{DB},null)`, `ScenarioId.S7("S7","S7 call-error",{DB},CALL_ERROR)`; `ScenarioJudge.s7(Result, Result)`(=`s1` 기준), `ScenarioJudge.s0(Result)`(min=responded, ideal=status<500); `RunPlanner.cellOf`: S0은 단위의 injector·wiring을 그대로.

- [ ] **Step 1: 실패 테스트**:
  - `ScenarioJudgeTest#s7`: 503 → min·ideal, 500 → min만, timeout → 둘 다 false.
  - `ScenarioRunnerTest#s0NoInjection`: 가짜 주입기 inject 호출 0회, 셀 injector=단위 값, 증거에 `status=200 (…ms`, 저널 행 0. `#s7CallError`: CALL_ERROR 지원 가짜 주입기로 15초 프로브(가짜 env가 받은 타임아웃 기록 =15). 미지원이면 NS.
  - `RunPlannerTest#defaultsExcludeS0S7`, 기존 `#rootConfigReproducesBaselineScope` 유지.
  - `ReportVerifierTest#httpEvidenceIncludesS0S7`: 증거 형식이 틀린 S0·S7 셀 → 위반.
- [ ] **Step 2:** FAIL. **Step 3:** 구현(`ScenarioRunner.run`의 분기: S0은 `runS0()`, S6 기존, 나머지 `runSpi`; `spec()`에 `S7 -> FaultSpec.callError(dep)`; `HTTP_EVIDENCE`에 S0·S7). **Step 4:** `-Ptags=Unit` PASS.
- [ ] **Step 5:** 커밋 `feat(scenario): S0 no-fault and S7 call-error scenarios`.

### Task 7: 반복 측정 — attempts, 집계, 저널 키

**REQ-IDs:** REQ-079, REQ-080, REQ-081, REQ-071

**Files:**
- Create: `report/Attempt.java`, `report/AttemptAggregation.java`, `report/AttemptAggregationTest.java`
- Modify: `report/Cell.java`, `report/Journal.java`, `report/JournalSummary.java`, `report/CellStore.java`, `scenario/ScenarioRunner.java`, 테스트 `ScenarioRunnerTest`, `JournalTest`, `CellStoreTest`

**Interfaces:**
- Produces:
  - `record Attempt(Verdict verdict, String status /*HTTP: "200"|"TIMEOUT"|"CONN_ERROR"*/, Long elapsedMs, Integer responded, Integer total, Long maxMs, Boolean recovered, boolean boundary, String evidence)` — `@JsonInclude(NON_NULL)`.
  - `Cell`에 `List<Attempt> attempts`, `Boolean flaky`(둘 다 `@JsonInclude(NON_NULL)`, 기존 생성자 오버로드로 null 기본).
  - `AttemptAggregation.aggregate(List<Attempt>): Verdict`(RED 우선 → 최빈값 → 동률 INVALID>NS>NA>PASS), `representative(List<Attempt>): int`, `flaky(ScenarioId, List<Attempt>): boolean`, `boundary(int probeTimeoutSec, Long elapsedMs): boolean`(`elapsed >= timeout*900`, 응답 없는 시도는 false).
  - `JournalEntry`에 `String domain, String wiring, Integer attempt, String verifyMode` 추가(Jackson 읽기 시 없으면 null).
  - `ScenarioRunner`가 `RunUnit.repeatOf(s)`만큼 시도, abort 시 중단. `ScenarioRunner.run(unit, env, ctx, boolean attemptsAlways)` — 비교 저장소면 반복 1도 attempts 1개.
- [ ] **Step 1: 실패 테스트**:
  - `AttemptAggregationTest#redWins`([PASS,PASS,RED]→RED), `#majority`([PASS,INVALID,PASS]→PASS), `#tieOrder`([PASS,INVALID]→INVALID), `#representativeAttempt`(min·ideal·evidence 출처 = 집계 verdict와 같은 첫 시도), `#flaky`(REQ-080의 다섯 예), `#boundaryThresholds`(36000/35999 @40, 27000 @30, 13500/13499 @15, TIMEOUT→false), `#nsSkipsAttempts`(NS 셀은 attempts 없음), `#gapStoreJsonUnchanged`(attempts·flaky null인 셀 직렬화에 두 키 없음, 기존 픽스처 JSON과 바이트 동일).
  - `ScenarioRunnerTest#repeatWritesOneRowPerAttempt`: repeat 3 S2 → 저널 행 3(attempt 1·2·3, domain·wiring 채움), 셀 attempts 3. `#abortStopsRemainingAttempts`: 2번째 시도 원복 실패 → attempts 2, 이후 시나리오 `INVALID(선행 원복 실패)`. `#prepareFailureInvalidatesSpiCells`: `prepareFailure()` 있는 가짜 주입기 → SPI 셀 전부 `INVALID(준비 실패: …)`, inject 0회, S0은 측정.
  - `JournalTest#summaryCountsReportRowsOnly`: prepare·cleanup 행은 요약에 없음.
- [ ] **Step 2:** FAIL. **Step 3:** 구현. **Step 4:** `-Ptags=Unit` PASS.
- [ ] **Step 5:** `AttemptAggregationTest` 게이트 목록 추가, 커밋 `feat(report): repeated attempts, aggregation, flaky/boundary, journal keys`.

### Task 8: report 설정 — 저장소 선택, 렌더링 끄기, 저널 사본, 비교 검사

**REQ-IDs:** REQ-075, REQ-081, REQ-094

**Files:**
- Modify: `report/RunContext.java`, `report/RunMeta.java`, `report/RunMetaIo.java`, `report/RenderReportCli.java`, `report/ReportVerifier.java`, `report/VerifyReportCli.java`, `scenario/ScenarioClassSupport.java`, `ReportVerifierTest`
- Create: `report/RunContextTest.java`, `report/RenderReportCliTest.java`, `report/RunMetaIoTest.java`, `report/CtkResults.java`(스키마만: `record CtkResults(String runId, List<Experiment> experiments, String skipped) { record Experiment(String name, String status, long durationMs, boolean rolledBack, String residual) }`)

**Interfaces:**
- Consumes: Task 2 `ReportConfig`, Task 7 `Cell.attempts`.
- Produces: `RunMeta`에 `String cellStore`; `RunMetaIo.latestReportDir(Path buildChaos, String cellStore)`; `RunContext.finish(cfg)`가 `cfg.report().cellStore()`에 병합하고 `keepJournals`면 `docs/reports/compare-journals/<runId>.jsonl`로 복사; `RenderReportCli`는 `gapReport=false`면 아무 파일도 쓰지 않고 종료; `ReportVerifier.verify(runDir, cfg)`에 비교 검사 ①~⑤와 저널 매칭 키(셀 키 + attempt), `gapReport=false`면 저널 요약 검사 생략. CTK 조건 판단은 Task 13의 `CtkConditions.applies(cfg)`를 쓴다(Task 8에서는 인터페이스 `static boolean applies(HarnessConfig)`만 만들고 Task 13에서 채움).
- [ ] **Step 1: 실패 테스트**:
  - `RunContextTest#reportConfigSelectsStoreAndCopiesJournal`, `#createsCompareStoreOnFirstRun`(임시 루트, 저장소 파일 없음 → 생성).
  - `RenderReportCliTest#gapReportFalseWritesNothing`: 임시 루트의 gap 리포트·저널 요약 해시 불변.
  - `RunMetaIoTest#latestRunDirMatchesCellStore`: 최신 디렉터리가 비교 실행이어도 gap 설정은 그 이전 gap 실행을 고름.
  - `ReportVerifierTest#journalSummaryNotRequiredWhenGapReportOff`, `#journalMatchesFullCellKeyAndAttempts`(DB/REDIS 동명 셀, docker-pause proxied/direct 셀 — 거짓 위반 없음; 행 부족 → 위반), `#compareChecksScopedToRun`(이전 runId의 INVALID 셀은 무시, 이번 runId INVALID·attempts 부족·사본 없음·ctk runId 불일치·residual active 각각 위반).
- [ ] **Step 2:** FAIL. **Step 3:** 구현. **Step 4:** `-Ptags=Unit` PASS.
- [ ] **Step 5:** 새 테스트 클래스 3개 게이트 목록 추가, 커밋 `feat(report): configurable cell store, compare checks in verifyReport`.

### Task 9: 변형 이미지 빌드·tools.lock·fetchTools

**REQ-IDs:** REQ-082, REQ-083, REQ-084, REQ-085

**Files:**
- Create: `scripts/tools.lock`, `scripts/fetch-tools.sh`, `docker/petclinic-cm4sb/Dockerfile`, `docker/petclinic-cbjvm/Dockerfile`, `tools/ToolsLock.java`, `tools/ToolsLockTest.java`
- Modify: `image/ImageBuilder.java`, `image/BuildImagesCli.java`, `image/ImageBuilderTest.java`, `build.gradle`(`fetchTools` 태스크), `scripts/verify-build-contracts.sh`(fetch-tools 오프라인 단계)

**Interfaces:**
- Produces: `tools.lock` 형식 `key=value` 줄(`netshoot.image`, `pumba.image`, `pumba.tcImage`, `curl.image`, `ctk.image`, `temurin.jdk.image`, `chaosblade.version`, `chaosblade.linux_arm64.sha256`, `chaosblade.linux_amd64.sha256`, `cm4sb.jar.sha256`, `spring-instrument.jar.sha256`, `spring-boot-restclient.jar.sha256`, `spring-boot-http-client.jar.sha256`); 이미지 값은 `repo:tag@sha256:…`. `ToolsLock.load(Path root): Map<String,String>`, `ToolsLock.pumbaTcImage(Path root)`; `ImageBuilder.variantBuildArgs(TargetConfig t, String variant, String baseImageId, Map<String,String> baseLabels, Path root): List<String>`; `ImageBuilder.buildVariants(TargetConfig t, Path root): List<BuildResult>`.
- [ ] **Step 1: 실패 테스트**:
  - `ImageBuilderTest#variantBuildRelabels`: `variantBuildArgs` 결과에 `--build-arg BASE_IMAGE=chaos-petclinic:local`, 기본 이미지의 `org.opencontainers.image.revision`·`chaos.dirty`·`chaos.ref` `--label`, `chaos.variant=cm4sb`, `chaos.base.id=<입력 ID>`, `chaos.dockerfile.sha=<sha256(Dockerfile)>`, 이미지 태그 `chaos-petclinic-cm4sb:local`, 컨텍스트 = Dockerfile 디렉터리.
  - `ToolsLockTest#allPinsMatchLock`: 두 Dockerfile·`scripts/injectors/*.sh`·`fetch-tools.sh`에서 정규식으로 찾은 다이제스트·sha256이 모두 lock 값과 같다(어댑터가 없으면 Task 10 이후 다시 녹색).
  - 빌드 계약 단계 `fetch-tools offline`: 가짜 tarball + 임시 lock + `TOOLS_BASE_URL=file://…` → 성공 시 `build/tools/chaosblade-1.8.2-linux_<docker server arch>/` 존재; sha 불일치 lock → non-zero이고 `build/tools/` 아래 새 항목 없음. 계약 스크립트 cleanup에 `build/tools` 테스트 산출물 제거 추가.
- [ ] **Step 2:** FAIL. 
- [ ] **Step 3:** 구현. Dockerfile은 설계 6.5대로(cm4sb: `ADD --checksum` jar 4개 + PropertiesLauncher ENTRYPOINT; cbjvm: `FROM ${BASE_IMAGE} AS base` → temurin JDK 다이제스트, `ARG TARGETARCH`로 URL·sha 분기, `sha256sum -c`, `/opt/chaosblade`, WORKDIR·EXPOSE·ENTRYPOINT 재선언). 체크섬 실제 값은 spike에서 받은 파일로 계산해 lock에 적는다(jar는 Maven Central `.sha1`이 아니라 직접 sha256). `fetch-tools.sh`는 임시 디렉터리에 받고 검증 후 `mv`(실패 시 임시 삭제), 이어서 lock의 이미지 전부 `docker pull`(오프라인 계약 단계는 `TOOLS_SKIP_PULL=1`). petclinic 대상에 `variants` 추가는 Task 11의 비교 설정에서만.
- [ ] **Step 4:** `./gradlew test -Ptags=Unit` PASS, `scripts/verify-build-contracts.sh` PASS, 로컬 `./gradlew fetchTools buildImages -Pchaos.config=config/compare-petclinic.yaml`(Task 11 이후 재실행) — 이 태스크에서는 임시 설정으로 변형 2개 빌드 후 `docker inspect` 라벨을 ledger에 기록.
- [ ] **Step 5:** `ToolsLockTest` 게이트 목록 추가, 커밋 `feat(image): variant images with relabeling, tools.lock, fetchTools`.

### Task 10: 어댑터 스크립트 5종

**REQ-IDs:** REQ-087, REQ-088, REQ-089, REQ-090, REQ-091, REQ-092

**Files:**
- Create: `scripts/injectors/netem.sh`, `pumba.sh`, `chaosblade-net.sh`, `chaosblade-jvm.sh`, `cm4sb.sh`, `scripts/injectors/lib.sh`(공통: lock 읽기, 라벨, 기본 경로 인터페이스 탐지, `wait_active <상한초> <status 명령…>`), `tools/AdapterScriptTest.java`(@Unit)

**Interfaces:**
- Consumes: Task 9 `tools.lock`.
- Produces(어댑터 CLI 계약, 모든 스크립트 공통): `<script> <action> <args…>`; action ∈ `latency|refuse|blackhole|reset|error|recover|status|prepare|cleanup`(도구별 지원분만); status는 `active|clean|mismatch` 한 단어; inject는 독립 확인 수단이 있으면 `wait_active`(기본 20초, 환경변수 `CHAOS_WAIT_ACTIVE_SECONDS`로 재정의) 후 반환; 보조 컨테이너에 세 라벨. 인자 순서:
  - `netem.sh <action> <depContainer> <depPort> <runId> <stackId> [ms]`
  - `pumba.sh <action> <depContainer> <runId> <stackId> [ms]`
  - `chaosblade-net.sh <action> <depContainer> <depPort> <runId> <stackId> [ms]`(prepare/cleanup 포함)
  - `chaosblade-jvm.sh <action> <serviceContainer> [ms]`(prepare 포함)
  - `cm4sb.sh <action> <serviceContainer> <servicePort> [kind] [ms]`; `CM4SB_BASE_URL` 설정 시 호스트 `curl`로 그 URL 사용.
- [ ] **Step 1: 실패 테스트**(`AdapterScriptTest`, 스크립트를 ProcessBuilder로 실행):
  - `cm4sbStatusThreeStates`: WireMock `/actuator/chaosmonkey/status`·`/assaults` 스텁 3가지 → `status c 0 latency 3000`이 각각 `active`/`clean`/`mismatch`.
  - `pumbaInjectFailsWhenNeverObserved`: PATH 앞 가짜 `docker`(run은 성공, qdisc 조회는 `qdisc noqueue`만) + `CHAOS_WAIT_ACTIVE_SECONDS=2` → non-zero, 소요 < 5초.
  - `recoverIsIdempotent`: 가짜 `docker`가 삭제 명령에 "No such file" 류 오류를 내도 `netem.sh recover …` exit 0.
  - `unknownActionFails`: 각 스크립트 `foo` → exit 2와 사용법 출력.
- [ ] **Step 2:** FAIL. **Step 3:** 구현(명령은 설계 6.4 표와 spike 기록 그대로; ChaosBlade 플래그 차이 — delay `--local-port`, drop `--destination-port … --network-traffic in`; Pumba `--jitter 0`, 대상 이름은 `docker inspect -f '{{.Name}}'`; cm4sb recover = disable + assaults 기본값 POST). **Step 4:** PASS, `ToolsLockTest` PASS.
- [ ] **Step 5:** `AdapterScriptTest` 게이트 목록 추가, 커밋 `feat(injectors): adapter scripts for netem, pumba, chaosblade-net, chaosblade-jvm, cm4sb`.

### Task 11: 비교 설정과 계획 검증

**REQ-IDs:** REQ-093, REQ-100, REQ-103

**Files:**
- Create: `config/compare-petclinic.yaml`, `config/compare-authuser-local.yaml`
- Modify: `plan/RunPlannerTest.java`, `.github/workflows/gate.yml`(validate step)

**Interfaces:**
- Consumes: Task 2~10 전부의 설정 키·어댑터 인자.
- Produces: 주입기 정의 7종(설계 6.1 표의 injectionPoint·unit·verifyMode·selfTest·지원 종류·배선), petclinic `variants`, `report: {cellStore: docs/reports/compare-cells.json, gapReport: false, keepJournals: true}`, runs(S0,S1,S1b,S2,S3,S4,S5,S7; `repeat: {S1b: 3, S2: 3, S4: 3}`).
- [ ] **Step 1: 실패 테스트** `RunPlannerTest#compareConfigPlans56CellsWithExpectedNs`: 56셀; 각 셀에 대해 `requiredFault`가 있고 주입기 설정 지원 종류에 없으면 NS 예상 → 그 키 집합이 설계 표의 24키(테스트 안에 리터럴 목록)와 같다.
- [ ] **Step 2:** FAIL(파일 없음). **Step 3:** 두 설정 작성, `./gradlew validateChaosConfig -Pchaos.config=config/compare-petclinic.yaml` 통과, gate.yml에 그 단계 추가. **Step 4:** PASS.
- [ ] **Step 5:** 커밋 `feat(config): compare-petclinic and local auth-user comparison configs`.

### Task 12: 서비스 self-test

**REQ-IDs:** REQ-086, REQ-087, REQ-088, REQ-089, REQ-090, REQ-091, REQ-092, REQ-068, REQ-073

**Files:**
- Create: `selftest/ServiceInjectorSelfTest.java`, `support/ServiceSelfTestTag.java`(`@Tag("ServiceSelfTest")`)
- Modify: `build.gradle`(`serviceSelfTest` Test 태스크: `includeTags('ServiceSelfTest')`, `resetRunIds`, strict 전달), `scripts/verify-build-contracts.sh`(게이트 JUnit XML에 `ServiceInjectorSelfTest` testcase 0건 단계)

**Interfaces:**
- Consumes: `SelfTestEnumeration.serviceInjectors`, `ChaosStack.forTarget`, `HttpProbe`, Task 10 어댑터.
- Produces: 파라미터 이름 `"[<injector>] <kind>"`(매트릭스 표기 `ServiceInjectorSelfTest[netem]`).
- [ ] **Step 1: 수용 테스트 작성**(외부 루프): 주입기·지원 종류마다 — 스택 기동(selfTestTarget, 대상 의존성 전부, 6.1 배선) → baseline 프로브 → inject → `verifyActive==ACTIVE` → REQ-086 표 판정(LATENCY 40초 프로브, `elapsed ≥ baseline+1000` 또는 타임아웃; DOWN 계열 15초 비-2xx; CALL_ERROR 15초 5xx) → `docker ps --filter label=chaos.stack=<id>` 보조 컨테이너 라벨 확인(해당 도구만) → recover → recover 한 번 더(멱등) → `verifyClean==INACTIVE`(self-reported면 status `clean`) → 30초 내 baseline 복귀. 종류당 `assertTimeoutPreemptively(150s)`. 서비스 컨테이너 이미지 ID == 변형 이미지 ID 단언. 미지원 종류 → `UnsupportedFaultException`. chaosblade-jvm은 스택당 `source=prepare` 행 1개.
- [ ] **Step 2:** `./gradlew fetchTools buildImages serviceSelfTest -Pchaos.config=config/compare-petclinic.yaml -Pchaos.strictImages=true` → 실패 케이스를 확인하며 Task 10 어댑터를 고친다(systematic-debugging, 재현은 해당 주입기·종류만 `--tests` 필터).
- [ ] **Step 3:** 전부 PASS + `scripts/verify-no-leaks.sh` 누수 0. 기본 `./gradlew test`(공개 설정)에서 0건임을 계약 스크립트로 확인.
- [ ] **Step 4:** 요구사항 매트릭스 REQ-086~092 상태 갱신, 커밋 `test(selftest): service-stack self-test for new injectors`.

### Task 13: Chaos Toolkit 실험

**REQ-IDs:** REQ-097, REQ-098

**Files:**
- Create: `ctk/experiments/s2-cm4sb-latency.json`, `s7-cm4sb-error.json`, `s1-toxiproxy-down.json`, `ctk/CtkConditions.java`, `ctk/CtkContainers.java`, `ctk/CtkConditionsTest.java`, `ctk/CtkContainersTest.java`, `CtkExperimentScenarioTest.java`(@ChaosScenario)
- Modify: `report/CtkResults.java`(Task 8 스키마 사용)

**Interfaces:**
- Produces: `CtkConditions.applies(HarnessConfig): boolean`(cm4sb 주입기 존재 && petclinic `variants.cm4sb`), `CtkConditions.recordSkip(Path runDir, String reason)`; `CtkContainers.create(Network net, Path experimentsDir, String runId): GenericContainer<?>`(docker.sock 바인드 없음, `test-run` 라벨, `/w` 읽기 전용, 명령 `chaos run --rollback-strategy always <file>`); 실험 JSON은 `${service}`가 아닌 고정 호스트 `service:8080`, `toxiproxy:8474`, 프록시 이름은 하니스의 DB 프록시 이름(`StackWiring`에서 확인한 값).
- [ ] **Step 1: 실패 테스트**: `CtkConditionsTest#skipWritesReasonOnly`(공개 설정 → false, `skipped.txt`만 생기고 `ctk-results.json`·meta 불변), `CtkContainersTest#noDockerSockAndLabeled`(컨테이너 정의의 바인드·라벨 검사, 기동 안 함).
- [ ] **Step 2:** FAIL. **Step 3:** 구현. `CtkExperimentScenarioTest`는 조건 불충족이면 skip 기록 후 `Assumptions.abort`. 실험마다 스택(petclinic, cm4sb 주입기, DB proxied) → CTK 컨테이너 실행·종료 대기 → journal.json에서 status·rollbacks 추출 → `cm4sb.sh status`·프록시 enabled로 residual → `ctk-results.json` 저장, journal 원본은 `build/chaos/<runId>/ctk/`.
- [ ] **Step 4:** 단위 PASS. E2E는 Task 16에서 `compareReport`로.
- [ ] **Step 5:** 두 단위 테스트 게이트 목록 추가, 커밋 `feat(ctk): Chaos Toolkit experiments with residual check`.

### Task 14: renderComparison과 compareReport

**REQ-IDs:** REQ-095, REQ-096, REQ-094

**Files:**
- Create: `report/ComparisonRenderer.java`, `report/RenderComparisonCli.java`, `report/ComparisonRendererTest.java`
- Modify: `build.gradle`(`renderComparison` JavaExec, `compareReport` 태스크 = `fetchTools`→`chaosReport`→`verifyReport`→`renderComparison`, `-Pchaos.config` 없으면 `GradleException`), `scripts/verify-build-contracts.sh`(compareReport 설정 누락 실패 단계), `docs/DocDrift` 대상은 Task 16

**Interfaces:**
- Consumes: Task 7 `Cell.attempts`, Task 8 저널 사본·`CtkResults`, 설정의 주입기 정의.
- Produces: `ComparisonRenderer.render(List<Cell> cells, Map<String, List<JournalEntry>> journalsByRun, Map<String, CommandInjectorConfig or Toxiproxy meta> injectors, CtkResults ctk): String`; `RenderComparisonCli`가 `config/compare-*.yaml` 합집합으로 주입기 정의를 읽고, 미참조 사본을 지운 뒤 `docs/tool-comparison/matrix.md`를 쓴다.
- [ ] **Step 1: 실패 테스트**(`ComparisonRendererTest`, `ReportFixtures` 확장): `#deterministicFourTables`(두 번 렌더링 바이트 동일, 표 1~4 머리글 존재, 열 순서 = 6.1 순서 × 배선), `#markers`(flaky·boundary·self-reported·netem S1/S3 "동일 규칙" 각주), `#missingAndOrphanJournals`(사본 없는 runId → 표 3 제외 + 누락 목록, 미참조 사본 파일 삭제).
- [ ] **Step 2:** FAIL. **Step 3:** 구현(표 4 고정 문구는 설계 6.8 "대조 셀 주의"). **Step 4:** PASS, 계약 스크립트 PASS.
- [ ] **Step 5:** 게이트 목록 추가, 커밋 `feat(report): comparison matrix renderer and compareReport task`.

### Task 15: 누수 게이트 확장과 비교 workflow

**REQ-IDs:** REQ-099, REQ-100

**Files:**
- Modify: `scripts/verify-no-leaks.sh`(`--tc-image`: lock의 tc 이미지 ancestor 컨테이너 0), `scripts/verify-build-contracts.sh`(tc-image 양성·음성 대조: alpine을 가짜 lock 값으로)
- Create: `.github/workflows/compare.yml`, `gate/WorkflowContractTest.java`(@Unit, SnakeYAML/Jackson YAML로 파싱)

- [ ] **Step 1: 실패 테스트** `WorkflowContractTest#compareWorkflowShape`(트리거 3종, 라벨 조건 `run-compare`, 단계 순서 fetchTools buildImages(strict) → serviceSelfTest(strict) → 누수(`--all-labels --tc-image`) → compareReport(strict) → 누수, `timeout-minutes`, `concurrency`, 아티팩트 업로드), `#gateValidatesCompareConfig`.
- [ ] **Step 2:** FAIL. **Step 3:** 작성. **Step 4:** PASS, 계약 스크립트 PASS.
- [ ] **Step 5:** 게이트 목록 추가, 커밋 `ci: comparison workflow and tc-image leak check`.

### Task 16: 실측 실행(E2E)과 회귀

**REQ-IDs:** REQ-094, REQ-097, REQ-099, REQ-101, REQ-103, REQ-104

- [ ] **Step 1:** `./gradlew fetchTools buildImages serviceSelfTest compareReport -Pchaos.config=config/compare-petclinic.yaml -Pchaos.strictImages=true` → exit 0, 각 호출 뒤 `scripts/verify-no-leaks.sh` 누수 0. 실행 전후 `gap-cells.json`·gap 리포트·`docs/injector-journal/*` `shasum` 동일. runId를 매트릭스 증거로.
- [ ] **Step 2:** 로컬 auth-user: 같은 명령을 `config/compare-authuser-local.yaml`로(REQ-103, Could — 실패하면 원인 기록 후 🔵).
- [ ] **Step 3:** 회귀: 공개 게이트(`buildImages test` + 계약 + 누수), 루트 게이트, 루트 `chaosReport verifyReport`(81셀, INVALID 0, 직전 runId 대비 변화 셀은 `docs/reports/notes.md`에 원인).
- [ ] **Step 4:** `./gradlew renderComparison -Pchaos.config=config/compare-petclinic.yaml`로 matrix.md 생성, `verifyGateCoverage` OK(REQ-104), 요구사항 매트릭스 갱신.
- [ ] **Step 5:** 커밋 `docs(report): comparison run results (compare-cells, matrix, ctk-results)`.

### Task 17: 비교 문서와 문서 드리프트 검사

**REQ-IDs:** REQ-102, REQ-105, REQ-106

**Files:**
- Create: `docs/tool-comparison/README.md`, `usage-notes.md`, `selection-guide.md`
- Modify: `README.md`, `docs/DocDriftTest.java`(scope 확장 + `#usageNotesHaveRequiredSections`, `#selectionGuideCitesExistingCells`, `#matrixMatchesRender`), `docs/superpowers/requirements/2026-11-30-config-injector-requirements.md`(개정 참조 줄), `docs/tool-comparison/decisions.md`(실행 중 ruling 반영)

- [ ] **Step 1: 실패 테스트**: 세 DocDrift 메서드(필수 절 제목 목록은 REQ-102 그대로, 인용 셀 키 정규식 `[a-z0-9-]+\|(proxied|direct|n/a)\|[A-Z]+\|[a-z0-9-]+\|[SKI][0-9b]+`가 비교 저장소에 실재, matrix.md == 렌더링).
- [ ] **Step 2:** FAIL. **Step 3:** 문서 작성(writing-documentation 규칙; usage-notes는 spike 기록·amd64 smoke·Task 16 실측·저널 지표만 근거로; selection-guide는 n=1 규칙·추측 표시). **Step 4:** PASS.
- [ ] **Step 5:** 커밋 `docs: tool comparison usage notes, selection guide, README`. Drive·Evernote 업로드(DoD 절차).

### Task 18: PR 게이트 전 검토와 라벨 run

**REQ-IDs:** REQ-100, REQ-101

- [ ] **Step 1:** 전체 회귀 재실행(Task 16 Step 3) 결과를 ledger에.
- [ ] **Step 2:** 스펙 준수 리뷰(general-purpose, 설계·요구사항 대비) → 코드 품질 리뷰(`pr-review-toolkit:code-reviewer`) → 지적 처리. SonarQube는 CI에서.
- [ ] **Step 3:** PR 생성, `run-compare` 라벨 → compare job green run URL을 매트릭스 증거로(REQ-100).
