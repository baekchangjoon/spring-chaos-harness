# 3단계 자원 장애 도구 비교 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 서비스 컨테이너 자원 장애(R1 CPU 포화, R2 메모리 압박)를 도구 4종으로 비교한다. 여기에 S8(300ms 지연), tainted 대상의 앱 내부 도구 비교, auth-user 교차 비교를 더해 비교 매트릭스와 선택 가이드에 반영한다.

**Architecture:** 다음 두 가지를 바탕으로 2단계 측정 장치를 그대로 쓴다. 어댑터, verify, journal, 반복 측정, 비교 저장소가 해당한다.
- `Dependency`에 `SERVICE`를 더해 SPI 시그니처를 보존한다.
- 자원 시도의 제한 준비·원복·사망 판정은 ScenarioRunner의 자원 분기와 `ScenarioEnv` 확장이 맡는다.

**Tech Stack:** Java 21(test-only Gradle), JUnit 5, Testcontainers, Jackson YAML, bash 3.2 어댑터, Docker, stress-ng, ChaosBlade 1.8.2, Pumba 1.6.0

**Spec:** `docs/superpowers/specs/2026-12-01-phase3-resource-faults-design.md` (rev 3.2), 요구사항 `docs/superpowers/requirements/2026-12-01-phase3-requirements.md` (REQ-107~153)

## Global Constraints

- 대상 코드(tainted-*, petclinic) 수정 금지.
- 기존 셀 키·시나리오 ID·직렬화 이름 불변. 루트·ci-public `skipped` 불변(REQ-115).
- 산문은 한국어, 코드·식별자·커밋은 영어. 기존 Korean Javadoc 관례를 따른다.
- 어댑터는 bash 3.2 호환, fail-closed, `lib.sh` 규약(`inject|recover|status`, 출력 `active|clean`, 두 번 원복 안전).
- Docker 정리는 label·project·PID 범위만 쓴다. 컨테이너를 띄우는 테스트 뒤에는 `scripts/verify-no-leaks.sh --all-labels --tc-image`로 `누수 0`을 확인한다.
- 메모리 MB = MiB, 반올림 half-up, `bytes` = MiB × 1,048,576.
- R1: `--cpus 1`(`throttleCpu(100)`), workers 4, 활성 임계 80%. R2: 제한 1024MiB, H < 256 → INVALID, bytes = round(0.6 × H), activeMb = round(U0 + 0.6 × bytes), cleanMb = round(U0 + 0.3 × bytes).
- observe-load 벽시계 기한 25초, 장애 종류별 `timeoutSeconds: 60`, 시간 제한 도구는 120초.
- 이 브랜치는 `fix/deferred-minors`(PR #4, 현재 HEAD `1c88176`) 위에 쌓는다(같은 ScenarioRunner·ReportVerifier를 고친다). 기반이 바뀌면 다시 rebase한 뒤 게이트를 돌린다.
- 게이트 명령: 공개 게이트 `./gradlew test -Pchaos.config=config/ci-public.yaml`, 루트 게이트 `./gradlew test`(tainted sibling 필요). 각 Task의 "green"은 둘 다 통과를 뜻한다.
- 새 단위 테스트 클래스에는 `@Unit`을 붙이고, 만든 Task에서 바로 `build.gradle` `gateExpectedClasses`에 넣는다. 단일 테스트 확인은 `--tests '<정규화 클래스명>'`으로 좁힌다(패키지 와일드카드 금지: Docker self-test가 섞인다).
- S8·R1·R2 판정 프로브는 S1·S3·S7과 같이 `probeSec`(설정 `defaults.probeTimeoutSeconds`, 기본 15)를 쓰고, 경계 표식도 같은 값을 쓴다(`AttemptAggregation.boundary(s, ms, responded, probeSec)`).
- Docker 실행 순서: `./gradlew fetchTools buildImages -Pchaos.config=<설정> -Pchaos.strictImages=true` 다음 `./gradlew serviceSelfTest -Pchaos.config=<설정> -Pchaos.strictImages=true`.

## E2E 작성 시점과 완료 정의

- 이 저장소는 모든 코드가 `src/test` 단일 소스셋이다. 컴파일되지 않는 E2E가 있으면 게이트 전체가 깨진다. 그래서 Docker E2E(REQ-127~130)는 그 테스트가 쓰는 타입(Task 2·3·5)이 생긴 뒤인 Task 8 Step 1에서 먼저 작성하고, 실패를 확인한 뒤 구현한다(외부 루프). 단위 수준 수용 테스트는 각 Task Step 1에서 먼저 쓴다.
- 완료 정의(Task 12 Step 1에서 대조):
  - 요구사항 매트릭스 대상(Must 40 + 미연기 Should) 100% green, 각 green REQ와 통과 테스트명·실행 기록 대조
  - Docker E2E 4개와 실행 기록 REQ(115, 137, 139~143) green
  - 공개·루트 게이트, 계약 스크립트 통과
  - `verify-no-leaks.sh --all-labels --tc-image`(REQ-153 발동 시 `--stress-image` 포함) 누수 0

## Review Focus

1. 같은 스택에서 R1 다음 R2가 이어질 때 앞 시도의 CPU 쿼터가 남아 있으면 R2 측정이 오염된다. 제한 원복이 시나리오 경계마다 실행되는지 Task 5에서 가짜 env로 고정한다.
2. 프로브 도중 컨테이너가 재시작돼 `StartedAt`만 바뀌고 `Running = true`인 경우는 사망으로 잡아야 한다. Task 5 테스트에 포함한다.
3. `docker stats` 출력이 `--` 또는 빈 값(컨테이너 시작 직후)이면 observe-load는 그 샘플을 임계 미만으로 취급해야 한다. 오류로 끝나면 안 된다. Task 7 테스트에 포함한다.
4. 어댑터 PID 파일이 남은 상태(이전 실행 중단)에서 inject를 다시 하면, 기존 프로세스를 먼저 정리하거나 덮어써야 한다. 두 배 부하가 걸리면 안 된다. Task 7 테스트에 포함한다.
5. 비교 저장소에 2단계 셀이 이미 있을 때 3단계 실행이 다른 대상·시나리오의 셀을 지우지 않아야 한다(merge는 키별 교체). Task 10 실행 뒤 2단계 셀 수가 유지되는지 확인한다.

---

### Task 1: 기반 정리와 Pumba stress 확인

**REQ-IDs:** REQ-135

**Files:**
- Modify: 브랜치 기반(`git rebase fix/deferred-minors`)
- Create: `docs/tool-comparison/decisions.md`의 "D-31 이후" 절 초안(Pumba 확인 표)

- [ ] **Step 1:** `git rebase fix/deferred-minors`. 문서 커밋만 있어 충돌이 없어야 한다. `./gradlew -q validateChaosConfig`로 확인한다.
- [ ] **Step 1-1:** 코드 변경 0인 이 시점에 계획 키 스냅샷을 만든다. `src/test/resources/plan-snapshots/{ci-public,compare-authuser-local,service-selftest-netem}.keys`, `compare-petclinic-phase2.keys`(`RunPlanner.plan` → 셀 키, 정렬). 일회용 `@Unit` 테스트 대신 jshell이나 임시 main으로 뽑고 결과 파일만 커밋한다. Commit `test(plan): snapshot planned keys before phase 3`
- [ ] **Step 2:** spike 스택(petclinic + MySQL, 라벨 `test-run=spike-p3`)에서 §5.6의 5개 항목을 확인한다.
  - `pumba stress --duration 60s --stressors "--cpu 4 --cpu-load 100" <svc>`가 동작하는지(cgroup v2)
  - `docker stats <svc>`에 부하가 합산되는지
  - 보조 컨테이너 라벨(`docker inspect`)
  - pumba SIGTERM 시 정리
  - 기본 `--stress-image` 요구(`/cg-inject`)와 다이제스트
- [ ] **Step 3:** 같은 스택에서 `--memory 1024m` 하 U0, 프로브 전후 무부하 RSS 변동 폭(10회 프로브)을 잰다. 변동 폭이 0.3 × bytes(약 96MiB)를 넘으면 cleanMb 계수를 조정하는 Ruling을 남긴다.
- [ ] **Step 4:** 결과를 decisions.md에 표로 적는다(항목 5 × 로컬/CI. CI 열은 Task 12에서 채운다). 라벨을 붙일 수 있으면 REQ-153을 🔵로 바꾼다. spike 컨테이너를 라벨 범위로 정리하고 누수 0을 확인한다.
- [ ] **Step 5:** Commit `docs(phase3): pumba stress and memory headroom spike results`

### Task 2: 장애 대상·도메인·장애 종류

**REQ-IDs:** REQ-107, REQ-108, REQ-109, REQ-112(선언 부분), REQ-115(skipped 부분)

**Files:**
- Modify: `support/Dependency.java`, `config/Domain.java`, `injector/FaultKind.java`, `injector/FaultSpec.java`, `support/StackWiring.java`, `support/ChaosStack.java`(vars·배선 switch), `config/TargetConfig.java`(`hasDomain`), `plan/ScenarioId.java`(`defaults(SERVICE)` 빈 목록만. 시나리오 추가는 Task 4), `plan/RunPlanner.java`(`skipped()`가 SERVICE 제외), 기존 설정 5개(`CPU_SATURATE: unsupported`, `MEM_PRESSURE: unsupported`), exhaustive switch가 있는 테스트(`selftest/ServiceInjectorSelfTest.spec` 등. 컴파일 오류만 고친다)
- Test: `injector/FaultSpecTest.java`(새), `support/StackWiringTest.java`(새 또는 기존), `support/ChaosStackEnvTest.java`

**Interfaces:**
- Produces:
  - `Dependency.SERVICE`, `Domain.SERVICE`(`viaSpi()==true`, `dependency()==Dependency.SERVICE`)
  - `FaultKind.CPU_SATURATE`, `FaultKind.MEM_PRESSURE`
  - `FaultSpec.cpuSaturate(int workers)`, `FaultSpec.memPressure(long bytes, int pct, long activeMb, long cleanMb)`. 둘 다 dependency = SERVICE이고, params 키는 `workers`, `bytes`, `pct`, `activeMb`, `cleanMb`다.

- [ ] **Step 1:** 실패 테스트를 쓴다.
  - `FaultSpecTest`: `@DisplayName("REQ-109: …")`. `cpuSaturate(4)`이면 params = `Map.of("workers",4L)`. `memPressure(335544320L,85,683,587)`이면 params 4개.
  - `StackWiringTest#serviceHasNoProxy`(REQ-107): `alias(SERVICE)`, `proxyPort(SERVICE)`가 IllegalArgumentException.
  - `ChaosStackEnvTest#serviceVarsHaveNoDep`(REQ-108): SERVICE vars에 `service.container`·`run.id`·`stack.id`가 있고 `dep.`로 시작하는 키가 없다(스택 없이 vars 계산 경로를 쓰는 기존 테스트 패턴을 따른다).
  - `HarnessConfigTest#serviceDomainOnAllTargets`(REQ-107): 모든 대상에서 `hasDomain(SERVICE)`가 true이고 `defaults(SERVICE)`가 빈 목록.
  - `HarnessConfigTest#existingConfigsLoadWithResourceKinds`(REQ-112): 5개 설정 로드, 루트 = `baseline-keys.txt`, 3개 = 스냅샷, compare-petclinic ⊇ phase2 스냅샷.
  - `RunPlannerTest`(REQ-115): 루트 `skipped()` = 빈 목록, ci-public = 기존 목록(기존 단언 그대로, 기대값 변경 금지).
- [ ] **Step 2:** `./gradlew test -Pchaos.config=config/ci-public.yaml --tests 'com.chaos.injector.FaultSpecTest' --tests 'com.chaos.support.StackWiringTest' --tests 'com.chaos.support.ChaosStackEnvTest' --tests 'com.chaos.config.HarnessConfigTest' --tests 'com.chaos.plan.RunPlannerTest'` → 컴파일 실패 또는 FAIL을 확인한다.
- [ ] **Step 3:** 구현한다. exhaustive switch(`Domain.dependency`, `ChaosStack` 배선·vars, `StackWiring`, `ScenarioId.defaults`, `TargetConfig.hasDomain`)에 SERVICE 분기를 넣는다. `Dependency` Javadoc을 "장애 대상(인프라 의존성 또는 서비스 자신)"으로 고친다.
- [ ] **Step 4:** 위 테스트와 공개·루트 게이트 green을 확인한다. 새 enum 값 때문에 생긴 컴파일 오류만 고친다. skipped·계획 키·판정 기대값은 바꾸지 않는다. 새 클래스는 `@Unit` + `gateExpectedClasses`에 넣는다.
- [ ] **Step 5:** Commit `feat(spi): SERVICE fault target and resource fault kinds`

### Task 3: 설정·주입기 계약

**REQ-IDs:** REQ-110, REQ-111, REQ-113, REQ-126, REQ-134, REQ-107(대상별 지원)

**Files:**
- Modify: `config/Substitution.java`, `config/FaultCommandConfig.java`(`verifyCleanCommand`), `config/ConfigLoader.java`(resource 모드, `wiring.SERVICE` 거부, 변수 범위), `config/SelfTestMode.java`(`RESOURCE`), `injector/CommandInjector.java`(verifyClean argv·변수), `injector/ToxiproxyInjector.java`, `report/InjectorInfo.java`, `selftest/SelfTestEnumeration.java`, `support/ChaosStack.java`(`db.kind` 변수)
- Test: `HarnessConfigTest`, `CommandInjectorTest`, `ToxiproxyInjectorTest`, `InjectorInfoTest`(없으면 새), `SelfTestEnumerationTest`, `RunPlannerTest`

**Interfaces:**
- Produces:
  - `FaultCommandConfig.verifyCleanCommand()`: `List<String>`, null이면 verify를 쓴다.
  - `SelfTestMode.RESOURCE`, `SelfTestEnumeration.resourceInjectors(HarnessConfig)`
  - 치환 변수 `fault.workers|bytes|pct|activeMb|cleanMb`(장애 argv 범위), `db.kind`(스택 범위, 값 `mysql|postgres`)

- [ ] **Step 1:** 실패 테스트를 쓴다(각 `@DisplayName("REQ-xxx: …")`).
  - REQ-110: argv `${chaos.fault.bytes}`가 params로 치환되고, 훅 argv의 `${chaos.fault.bytes}`는 ConfigException, `${chaos.db.kind}`는 `mysql`.
  - REQ-111: toxiproxy 지원 집합이 정확히 6종이고, CPU_SATURATE 주입은 `UnsupportedFaultException`.
  - REQ-112(남은 부분): 새 종류를 미선언한 command 주입기는 ConfigException.
  - `verifyCleanCommand`의 argv도 infra 모드 변수 범위 검사(`validateForInfraOnly`)와 서비스 변수 검사 대상이다: infra 주입기의 `verifyCleanCommand`에 `${chaos.service.container}`가 있으면 ConfigException.
  - REQ-113: `wiring: { SERVICE: direct }` → ConfigException.
  - REQ-126: `verifyCleanCommand` 있으면 그 argv 실행. 없으면 verify. exit 0 & stdout = verifyCleanExpect → INACTIVE, 그 밖 → ACTIVE. `verifyCleanCommand`만 있고 expect 없음 → ConfigException.
  - REQ-107: CPU_SATURATE·DOWN_REFUSE 선언 command 주입기의 `supported(SERVICE)`={CPU_SATURATE}, `supported(DB)`={DOWN_REFUSE}.
  - REQ-134: `selfTest: resource` 주입기는 `resourceInjectors`에만, `service`는 `serviceInjectors`에만 있다.
- [ ] **Step 2:** 해당 테스트만 돌려 FAIL을 확인한다.
- [ ] **Step 3:** 구현한다. `CommandInjector.supported(dep)`는 자원 종류를 SERVICE에서만, 나머지를 의존성 대상에서만 돌려준다.
- [ ] **Step 4:** 해당 테스트, 공개·루트 게이트 green, `./gradlew -q validateChaosConfig -Pchaos.config=<각 설정>` 5회 OK를 확인한다.
- [ ] **Step 5:** Commit `feat(config): resource fault vars, verifyCleanCommand, resource self-test mode, explicit toxiproxy kinds`

### Task 4: 시나리오·계획·배선

**REQ-IDs:** REQ-114, REQ-116, REQ-117

**Files:**
- Modify: `plan/ScenarioId.java`(S8, R1, R2), `plan/RunPlanner.java`(SERVICE 단위 wiring NA, `cellOf`), `config/RunConfig.java`(SERVICE wiringFor → NA), `scenario/ScenarioClassSupport.java`(SERVICE → `{DB: DIRECT}`), `scenario/ScenarioJudge.java`(`s8`), `report/AttemptAggregation.java`(S8·R1·R2 프로브 15초)
- Test: `RunPlannerTest`, `ScenarioClassSupportTest`, `ScenarioJudgeTest`, `ScenarioIdTest`(없으면 새)

**Interfaces:**
- Produces:
  - `ScenarioId.S8("S8","S8 latency+300ms",{DB},LATENCY)`
  - `R1("R1","R1 cpu-saturate",{SERVICE},CPU_SATURATE)`, `R2("R2","R2 mem-pressure",{SERVICE},MEM_PRESSURE)`
  - `ScenarioJudge.s8(Result r, Result baseline)`

- [ ] **Step 1:** 실패 테스트를 쓴다.
  - REQ-114: 주입기 4개 × R1 계획 → 단위 wiring NA, 키 4개가 서로 다르고 형식이 `<inj>|n/a|SERVICE|petclinic|R1`이다.
  - REQ-116: SERVICE 단위 execute의 스택 wiring 맵 == `{DB: DIRECT}`.
  - REQ-117: S8 라벨·defaults(DB) 미포함, `s8`은 응답 & 상태 < 500일 때 ideal, `probeTimeoutSec(S8)==15`.
  - R1·R2: 라벨, defaults 미포함, `probeTimeoutSec==15`.
- [ ] **Step 2:** FAIL을 확인한다.
- [ ] **Step 3:** 구현한다. ScenarioRunner의 S8 분기(`probe(stim, probeSec)` + `s8`)와 `spec(S8) = latency(dep, 300)`도 여기서 넣는다.
- [ ] **Step 4:** 해당 테스트와 `./gradlew test` green을 확인한다.
- [ ] **Step 5:** Commit `feat(plan): S8/R1/R2 scenarios and SERVICE planning`

### Task 5: 자원 시도 러너

**REQ-IDs:** REQ-118, REQ-119, REQ-120, REQ-121, REQ-122, REQ-123, REQ-124

**Files:**
- Create: `scenario/ResourceBudget.java`, `scenario/ServiceState.java`(record), `scenario/ResourceLimit.java`(enum CPU_1CORE, MEM_1024), `scenario/Load.java`(record + `parse`)
- Modify: `scenario/ScenarioEnv.java`, `scenario/ScenarioRunner.java`(R1/R2 분기), `report/Journal.java`(JournalEntry `died`, NON_NULL)
- Test: `scenario/ResourceBudgetTest.java`(새), `scenario/LoadParseTest.java`(새), `ScenarioRunnerTest`(가짜 env 확장). 새 클래스는 `@Unit` + `gateExpectedClasses`.

**Interfaces:**
- Produces:
  - `ResourceBudget.of(long u0Mb)` → `Optional<ResourceBudget>`. 필드는 `bytes`, `activeMb`, `cleanMb`이고, H < 256이면 empty.
  - `ServiceState(String startedAt, int restartCount, boolean running, boolean oomKilled)`. `boolean diedSince(ServiceState start)`는 `!running || !startedAt.equals(start.startedAt) || restartCount != start.restartCount`다.
  - `ScenarioEnv`에 추가하는 default 메서드는 가짜 env 호환용이고, 기본 구현은 `UnsupportedOperationException`이다.
    - `void applyLimit(ResourceLimit l)`
    - `boolean restoreLimit(ResourceLimit l)`
    - `ServiceState serviceState()`
    - `Load observeLoad()`(`record Load(double cpuPct, long memMb)`)
  - `JournalEntry`에 `Boolean died`를 마지막 컴포넌트로 추가(NON_NULL). 기존 17-인자 생성자와 12-인자 레거시 생성자는 `died = null`로 위임해 기존 호출부 13곳이 그대로 컴파일된다. `ScenarioRunner.recordInjection`에 `died`를 받는 오버로드를 추가한다.
  - `Load.parse(String cpuPerc, String memUsage)` → `Optional<Load>`. 순수 함수이고 `--`·빈 값이면 empty, `700MiB / 1GiB`·`1.2GiB / 2GiB`·`98.5%`를 파싱한다. U0 측정에서 empty가 3회 연속이면 시도는 INVALID("관측 불가"), 프로브 직후 관측이 empty면 부하 소실과 같이 INVALID다.

- [ ] **Step 1:** 실패 테스트를 쓴다.
  - `ResourceBudgetTest`(REQ-119): U0 491 → (335544320, 683, 587). U0 768 → (161480704, 860, 814). U0 769 → empty.
  - `LoadParseTest`(REQ-123·119 보조): `--`·빈 값 → empty, `700MiB / 1GiB` → 700, `1.2GiB / 2GiB` → 1229, `98.5%` → 98.5.
  - `ScenarioRunnerTest`, 가짜 env 순서 기록 리스트:
    - `resourceAttemptOrder`(REQ-120): 순서 문자열 리스트가 설계 §5.3과 일치한다.
    - `resourceFinallyOnInjectException`(REQ-120)
    - `resourceFinallyOnProbeException`(REQ-120)
    - `resourceFinallyOnInterrupt`(REQ-120): recover·restoreLimit이 호출되고 인터럽트 표식이 다시 세워진다.
    - `restoreLimitFailureFollowsReq079`(REQ-120): 시도 2에서 restoreLimit false → attempts 2, 남은 시나리오 INVALID.
    - `deathAfterInjectIsRed`(REQ-121)
    - `deathBeforeVerdictOverridesPass`(REQ-121)
    - `startedAtChangeIsDeath`(REQ-121)
    - `oomFlagAloneIsNotDeath`(REQ-121)
    - `injectExceptionWithDeathIsRed`, `injectExceptionAliveIsInvalid`(REQ-121)
    - `deathJournalRow`(REQ-122): died=true, verifyActive UNVERIFIED(미실행), verifyClean = 재기동 후 값.
    - `loadLossIsInvalid`(REQ-123): 생존 & 관측 < 임계 → INVALID "부하 소실".
    - `resourceEvidenceCarriesLoad`(REQ-124): 프로브를 실행한 시도의 증거에 `부하 CPU 98%` 또는 `메모리 701/1024MB`. 사망 시도 증거는 `컨테이너 사망(<단계>)`.
    - `r1JudgedWithFourWorkers`(REQ-118): FaultSpec workers 4, ideal은 < 1000ms.
    - `r2InsufficientHeadroomInvalid`(REQ-119): U0 769 → INVALID "제한 하 여유 부족" + restoreLimit 호출.
- [ ] **Step 2:** FAIL을 확인한다.
- [ ] **Step 3:** ScenarioRunner에 자원 분기를 구현한다(설계 §5.3 순서, finally 블록, `Thread.interrupted()` 처리). 기존 SPI 분기와 겹치는 부분(baseline·finish·boundary)은 재사용한다. 반복 시도 루프(`measured`)는 그대로 쓴다.
- [ ] **Step 4:** 해당 테스트와 `./gradlew test` green을 확인한다.
- [ ] **Step 5:** Commit `feat(runner): resource attempt lifecycle with limits, death detection and load-loss check`

### Task 6: 리포트 검증

**REQ-IDs:** REQ-114, REQ-122, REQ-124, REQ-152

**Files:**
- Modify: `report/ReportVerifier.java`(지원 집합을 셀 도메인별로, `HTTP_EVIDENCE`에 S8·R1·R2, 증거 정규식에 부하 접미 허용)
- Test: `ReportVerifierTest`

- [ ] **Step 1:** 실패 테스트를 쓴다.
  - `supportedPerDomain`(REQ-152): SERVICE만 지원하는 주입기에서 SERVICE 셀 PASS와 DB 셀 N/S → 위반 0.
  - `serviceJournalMatches`(REQ-114): journal wiring `n/a`, dependency `SERVICE` → 매칭.
  - `diedRowCleanRequired`(REQ-122): died 행의 verifyClean INACTIVE → 0, ACTIVE → 위반.
  - `resourceEvidenceChecked`(REQ-124): R1 증거가 빈 문자열이면 위반. `컨테이너 사망(probe)` RED 셀은 위반 0.
- [ ] **Step 2:** FAIL을 확인한다.
- [ ] **Step 3:** 구현한다.
- [ ] **Step 4:** green을 확인한다.
- [ ] **Step 5:** Commit `feat(verify): per-domain support sets and resource evidence checks`

### Task 7: observe-load와 자원 어댑터

**REQ-IDs:** REQ-125, REQ-131, REQ-132, REQ-133, REQ-136

**Files:**
- Create: `scripts/injectors/observe-load.sh`, `scripts/injectors/shell-stress.sh`, `scripts/injectors/chaosblade-res.sh`, `scripts/injectors/stress-ng.sh`, `scripts/injectors/pumba-stress.sh`
- Modify: `scripts/injectors/chaosblade-jvm.sh`(`db.kind` 인자), `scripts/tools.lock`, `scripts/fetch-tools.sh`(stress-ng 바이너리 추출), `tools/ToolsLock.java` 최소 개수 표, `build.gradle`(`serviceSelfTest`에 `mustRunAfter 'fetchTools', 'buildImages'`)
- Test: `tools/AdapterScriptTest.java`(가짜 `docker` 셸 패턴 재사용), `tools/ObserveLoadScriptTest.java`(새), `ToolsLockTest`

**Interfaces:**
- Produces(argv 계약):
  - `observe-load.sh <cpu|mem> <container> <expect-active|expect-clean> <threshold>`
  - 어댑터 `inject|recover|status <container> …`. shell-stress·stress-ng·chaosblade-res·pumba-stress 모두 `cpu <workers>`와 `mem <bytes> <pct>` 하위 인자를 받는다.
  - `chaosblade-jvm.sh … <db.kind>`

- [ ] **Step 1:** 실패 테스트를 쓴다.
  - `ObserveLoadScriptTest`(REQ-125): 가짜 docker가 순서대로 값을 낸다.
    - cpu 85, 90 → active
    - 계속 10 → 25초 기한 뒤 clean. 테스트용 `OBSERVE_DEADLINE_SEC=3`, `OBSERVE_INTERVAL_SEC=0`으로 줄인다.
    - expect-clean 3회 미만 → clean
    - 컨테이너 없음 → clean
    - `--` 샘플은 임계 미만으로 취급(Review Focus 3)
    - mem `700MiB / 1GiB` 파싱
  - `AdapterScriptTest`:
    - 각 자원 어댑터 inject 인자 조립(REQ-132 값)
    - recover 두 번 exit 0
    - 정지 컨테이너 recover exit 0 + 상태 파일 삭제(REQ-131)
    - 도구 실패 시 stderr 진단 + non-zero
    - 남은 PID 파일이 있으면 inject 전에 정리하고 새로 쓴다(Review Focus 4). recover는 `/proc/<pid>/cmdline` 표식이 다르면 kill하지 않는다(REQ-131)
    - `chaosblade-jvm.sh`의 db.kind mysql/postgres/기타(REQ-136)
  - `ToolsLockTest`(REQ-133): 새 키(`stressng.image`, `pumba.stressImage`, `temurin.jdk8.image`, `temurin.jdk23.image`, `cm4sb-2.7.2.jar.sha256`, `cm4sb-3.2.2.jar.sha256`, `spring-instrument-5.3.31.jar.sha256`, `spring-instrument-6.2.1.jar.sha256`)와 파일별 최소 개수.
- [ ] **Step 2:** FAIL을 확인한다.
- [ ] **Step 3:** 스크립트를 구현한다(`lib.sh` 함수 재사용). 바이너리 복사는 stack 범위 prepare 훅용 하위 명령 `prepare <container>`로 둔다. tools.lock 값은 spike에서 확인한 sha256/다이제스트를 쓴다. Task 1 결과로 pumba stress 이미지를 정한다.
- [ ] **Step 4:** green을 확인한다.
- [ ] **Step 5:** Commit `feat(adapters): observe-load and resource fault adapters (shell, chaosblade, stress-ng, pumba)`

### Task 8: 실제 스택 연결과 Docker E2E

**REQ-IDs:** REQ-127, REQ-128, REQ-129, REQ-130, REQ-143, REQ-153

**Files:**
- Modify: `scenario/StackScenarioEnv.java`(`applyLimit`→`InstanceFaults.throttleCpu(100)`/`limitMemory(1024)`, `restoreLimit`→ 컨테이너가 멈춰 있으면 먼저 start한 뒤 `restoreCpu`/`restoreMemory`(현재 `restoreCpu`는 start하지 않는다), `serviceState` = `docker inspect`, `observeLoad` = `docker stats --no-stream` 결과를 `Load.parse`로), `support/HelperSweeper.java`·`scripts/verify-no-leaks.sh`(REQ-153, Task 1에서 라벨 불가일 때만)
- Create: `ServiceResourceScenarioTest.java`(`@ChaosScenario`, Instance 클래스 패턴), `selftest/ResourceInjectorSelfTest.java`, `selftest/ResourceLimitRestoreSelfTest.java`(둘 다 설정에 `selfTest: resource` 주입기가 없으면 Assumption skip), `src/test/resources/resource-selftest.yaml`
  - `resource-selftest.yaml`에는 무동작 주입기(`noop`), PID 1 종료 주입기(`killer`: inject = `docker kill <container>`), 실패 주입기(`failing`: inject exit 1)를 둔다.
- Test: 위 self-test(`ServiceSelfTest` 태그)

- [ ] **Step 1:** 외부 루프 E2E를 먼저 쓴다(🔴→🟡). REQ-128~130 테스트는 `resource-selftest.yaml`을 직접 `ConfigLoader.load`하고 `-Pchaos.config`와 무관하게 돈다(대상 petclinic 이미지, 없으면 FAIL). REQ-127 테스트만 `-Pchaos.config`의 `resourceInjectors`를 쓰고, 목록이 비면 Assumption skip한다.
  - `ResourceInjectorSelfTest#injectorKindOnServiceStack`(REQ-127): (주입기, 종류) 파라미터, 기대표대로.
  - `#noOpInjectorIsInvalid`(REQ-128)
  - `ResourceLimitRestoreSelfTest#limitsRestoredOnFailurePaths`(REQ-129): failing·verify 예외·killer 경로 뒤 CPU 쿼터 −1, 메모리 2GiB, running.
  - `#deathAttemptsAreRedAndRunVerifies`(REQ-130): killer × R2 × 3회, 전용 임시 run 디렉터리, `ReportVerifier.verify` 빈 목록.
- [ ] **Step 2:** `./gradlew serviceSelfTest -Pchaos.config=config/compare-petclinic.yaml` → REQ-128~130은 FAIL(`StackScenarioEnv` 자원 메서드 미구현 → UnsupportedOperationException), REQ-127은 Task 9 전까지 skip임을 확인한다.
- [ ] **Step 3:** StackScenarioEnv 메서드를 구현하고 `ServiceResourceScenarioTest`를 만든다. REQ-153이면 HelperSweeper와 누수 스크립트도 고친다.
- [ ] **Step 4:** REQ-128~130 E2E green과 누수 0을 확인한다. REQ-127 green은 Task 9 Step 4에서 확인한다.
- [ ] **Step 5:** Commit `feat(stack): resource limits, service state and load observation on real stacks; resource self-tests`

### Task 9: 비교 설정·변형 이미지·표 1

**REQ-IDs:** REQ-137, REQ-138, REQ-146

**Files:**
- Modify: `config/compare-petclinic.yaml`
  - SERVICE 주입기 4종(`selfTest: resource`, 네트워크 7종은 unsupported, `verifyMode: independent`, `timeoutSeconds: 60`, `verifyCleanCommand`)
  - S8 runs(지연 주입기 6종, repeat S8: 3)
  - R1·R2 runs(SERVICE 주입기 4종, repeat 3)
  - chaosblade-jvm argv에 `${chaos.db.kind}`
- Create: `config/compare-community.yaml`, `config/compare-analytics.yaml`, `docker/{community,analytics}-{cm4sb,cbjvm}/Dockerfile`(spike 기록 §2, `ADD --chmod=755`, 체크섬·다이제스트는 tools.lock 값)
- Modify: `report/RenderComparisonCli.java`, `report/ComparisonRenderer.java`(표 1 키 (설정 파일, 주입기), "설정" 열)
- Create(조건부): `config/local/compare-petclinic-local.yaml`(Task 1에서 pumba-stress가 로컬에서만 안 되면, 그 주입기를 뺀 로컬 실행용)
- Test: `RunPlannerTest`(REQ-146), `ComparisonRendererTest`(REQ-138), `ToolsLockTest`(새 Dockerfile)

- [ ] **Step 1:** 실패 테스트를 쓴다.
  - REQ-146 계획 셀:
    - petclinic: S8 × 6주입기 repeat 3, R1·R2 × 4주입기 repeat 3, SERVICE 단위 시나리오 순서 R1 → R2
    - community·analytics: 주입기 3 × {S0,S2,S4,S7,S8}, S2·S4·S7·S8 repeat 3
    - 공통: cellStore 경로, selfTestTarget
  - REQ-138: 같은 이름 cm4sb가 세 설정에 있을 때 표 1에 세 행·각 버전이 나온다.
- [ ] **Step 2:** FAIL을 확인한다.
- [ ] **Step 3:** 설정·Dockerfile·렌더러를 구현한다.
- [ ] **Step 4:** 단위 테스트를 확인한다. 이어서 아래를 실행한다(Task 8 E2E 포함). 전부 PASSED, 누수 0이어야 한다.
  - `./gradlew buildImages serviceSelfTest -Pchaos.config=config/compare-petclinic.yaml -Pchaos.strictImages=true`
  - 같은 명령을 community·analytics 설정으로 한 번씩(REQ-137)
  - 기대: petclinic은 전부 PASSED. community·analytics는 `ServiceInjectorSelfTest`의 cm4sb·chaosblade-jvm PASSED, REQ-127은 skip, REQ-128~130은 PASSED(petclinic 스택)
- [ ] **Step 5:** Commit `feat(compare): phase-3 compare configs, tainted variants and per-config injector info`

### Task 10: 비교 실행과 회귀

**REQ-IDs:** REQ-115, REQ-139, REQ-141, REQ-142, REQ-143

- [ ] **Step 1:** `./gradlew compareReport -Pchaos.config=config/compare-petclinic.yaml -Pchaos.strictImages=true`
  - Expected: `verifyReport: OK`, INVALID 0, 누수 0.
  - INVALID가 3회 연속인 조합은 REQ-139 처리 규칙대로 원인을 확인하고, Ruling을 남긴 뒤 다시 실행한다.
- [ ] **Step 2:** community·analytics 설정으로 같은 실행을 한다(REQ-141).
- [ ] **Step 3:** auth-user 실행(REQ-142). 이미 끝났으면 결과 runId를 쓴다.
- [ ] **Step 4:** 루트 회귀: `./gradlew chaosReport verifyReport`(루트 설정). Expected는 아래와 같다.
  - 81셀, INVALID 0, `meta.json.skipped` 동일.
  - 직전 runId 대비 판정 변화는 `docs/reports/notes.md`에 기록한다(REQ-115).
  - 비교 저장소의 2단계 셀 수가 유지된다(Review Focus 5).
- [ ] **Step 5:** 요구사항 매트릭스에 runId·결과를 기록하고, 저장소·matrix 생성물을 커밋한다. Commit `docs(compare): phase-3 comparison runs`

### Task 11: 문서·CI·게이트

**REQ-IDs:** REQ-135, REQ-144, REQ-145, REQ-147, REQ-148, REQ-149, REQ-150, REQ-151

**Files:**
- Modify:
  - `docs/tool-comparison/{usage-notes,selection-guide,decisions,README}.md`
  - `docs/reports/notes.md`
  - `.github/workflows/compare.yml`(self-test 단계 이름)
  - `docs/superpowers/requirements/2026-11-30-tool-comparison-requirements.md`(REQ-103 → 🟢)
- Test: `docs/DocDriftTest.java`(scope에 3단계 명세 추가, 도구 12개, D-31~38 표 행, 셀 키 정규식 `[SKIR]`, README 명령, decisions Pumba 표 5행, matrix에 SERVICE 도메인 행(R1·R2)과 S8 행), `gate/WorkflowContractTest.java`(단계 이름 단언, REQ-153 발동 시 `--stress-image`), `build.gradle` `gateExpectedClasses`(누락 점검만)

- [ ] **Step 1:** DocDriftTest·WorkflowContractTest에 새 단언을 추가하고 FAIL을 확인한다.
- [ ] **Step 2:** 문서를 쓴다. writing-documentation 규칙을 따른다(권장 경로 먼저, 자기 평가 금지). 결론은 Task 10 실측 수치를 인용한다.
- [ ] **Step 3:** compare.yml 이름을 바꾸고 `gateExpectedClasses`를 갱신한다.
- [ ] **Step 4:** 아래 셋을 확인한다.
  - `./gradlew test` green
  - `verifyGateCoverage: OK`
  - `scripts/verify-build-contracts.sh` 통과
- [ ] **Step 5:** Commit `docs(phase3): comparison docs, decisions D-31..38, workflow step name`

### Task 12: PR과 CI 라벨 실행

**REQ-IDs:** REQ-140

- [ ] **Step 1:** PR 게이트를 통과시킨다.
  - 전체 회귀: public·root gate, contract, serviceSelfTest, 누수 0
  - 스펙 준수 리뷰 → 코드 품질 리뷰(`pr-review-toolkit:code-reviewer`)
  - 지적 분류
- [ ] **Step 2:** `fix/deferred-minors`가 병합된 뒤 main 기준으로 rebase하고 PR을 연다. 라벨 `run-compare`를 붙인다.
- [ ] **Step 3:** Compare run이 green이면 run URL을 REQ-140 증거로 기록하고(문서 커밋), decisions.md Pumba 표의 CI 열을 채운다. CI 결과가 Task 1 로컬 결과와 다르면(설계 §5.6) 역전파한다: Task 9 설정(`unsupported` 또는 로컬 전용 설정) → Task 10 해당 실행 재실행 → Task 11 문서 갱신 → 라벨 run 재실행.
- [ ] **Step 4:** 문서를 Drive·Evernote에 올리고 메모리를 갱신한다.

## 자기검토

- **스펙 커버리지:** REQ-107~153의 47개가 모두 Task 1~12 헤더에 있다. REQ-153은 조건부(Task 1에 따라 🔵).
- **타입 일관성:** `ResourceBudget.of`, `ServiceState.diedSince`, `ScenarioEnv.applyLimit/restoreLimit/serviceState/observeLoad`, `FaultSpec.memPressure(long,int,long,long)`, `verifyCleanCommand`, `SelfTestMode.RESOURCE`가 Task 2·3·5·8에서 같은 이름이다.
- **비례:** 계획은 설계보다 짧고 코드 본문은 없다. 테스트 이름과 기대값만 둔다.

## 계획 리뷰 처리

리뷰어: Claude Fable 5.2(needs_revision), GPT 5.6 Sol(needs_revision), GLM-5(Gemini 슬롯 대체, approved_with_conditions).

| 지적 | 처리 |
|---|---|
| Task 2가 green이 될 수 없음(설정 선언·skipped 제외가 뒤 Task), 스냅샷 시점(Fable I1, GPT critical) | 반영: 스냅샷을 Task 1 Step 1-1로, 선언·skipped 제외를 Task 2로 |
| Task 8 skip/FAIL 모순, 가짜 주입기 로드 방식(Fable I2, GPT critical) | 반영: REQ-128~130은 픽스처 직접 로드·항상 실행, REQ-127만 skip 규칙 |
| matrix SERVICE "섹션"을 만드는 작업이 없음(GPT critical) | 반영: REQ-144를 행 단언으로 바꾸고 설계 §5.10 문장 수정 |
| Pumba CI 결과 역전파 없음, 로컬 전용 설정·`--stress-image` 누락(Fable I3, GPT) | 반영: Task 12 Step 3 역전파, Task 9 조건부 파일, Task 11 조건부 플래그 |
| E2E 작성 시점 사유·완료 정의 없음(Fable I4) | 반영: "E2E 작성 시점과 완료 정의" 절 |
| `@Unit` 태그·게이트 등록 시점, 와일드카드 필터(Fable I5) | 반영: Global Constraints, Task 2 필터 |
| S8·R1·R2 프로브 타임아웃 출처(Fable I6) | 반영: `probeSec` 사용 |
| `serviceSelfTest` 전에 `fetchTools` 필요(Fable I7) | 반영: Global Constraints 명령, `mustRunAfter` |
| `JournalEntry.died` 호환, Java 쪽 `docker stats` 파싱(Fable I8, GPT) | 반영: 호환 생성자·오버로드, `Load.parse` + `LoadParseTest` |
| bare `./gradlew test`는 공개 게이트가 아님(GPT) | 반영: 공개·루트 게이트 명령 명시 |
| `restoreCpu`가 멈춘 컨테이너를 start하지 않음(GPT) | 반영: `restoreLimit`이 먼저 start |
| `verifyCleanCommand`가 infra 변수 범위 검사에서 빠질 수 있음(GPT) | 반영: Task 3 테스트 |
| Dockerfile 경로 규칙(GLM) | 거절: `docker/community-cm4sb/`는 기존 `docker/petclinic-cm4sb/` 규칙과 같다 |
| 스냅샷 파일 경로 불명(GLM) | 반영: Task 1 Step 1-1에 경로 명시 |

