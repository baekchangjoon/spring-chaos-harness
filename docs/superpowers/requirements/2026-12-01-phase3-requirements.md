# 3단계(자원 장애 도구 비교와 비교 범위 확장) 요구사항명세

> 출처(design spec): docs/superpowers/specs/2026-12-01-phase3-resource-faults-design.md (rev 3.6)
> 완료 정의(DoD): 커버리지 대상 요구사항이 모두 ≥1개의 통과 수용 테스트(또는 아래 표기 규약의 실행 기록)를 가짐. 예외: 아래 3건은 PR을 연 뒤 CI 라벨 run(REQ-140)으로 충족하고 병합 전에 green이어야 한다. (1) REQ-140 자체, (2) REQ-135 결과 표의 CI 열, (3) REQ-127 pumba-stress 지원의 CI 확인. CI에서 pumba-stress가 실패하면 pumba-stress를 N/S로 선언하고 REQ-139 처리 규칙대로 비교 실행을 다시 돌린 뒤 라벨 run을 다시 한다(rev 2.4). rev 2.5: 첫 CI 실패(run 46677508304)는 도구 미지원이 아니라 부하 회계 방식(기본 모드의 자식 cgroup이 systemd 드라이버에서 대상에 합산되지 않음) 문제여서, N/S 대신 `--inject-cgroup`으로 고치고 petclinic 비교를 다시 돌렸다. 같은 DoD 예외로 재실행 라벨 run에서 확인한다.
> REQ-ID는 REQ-107부터 이어 쓴다(REQ-065~106은 2단계 명세). rev 2: 3-벤더 리뷰 반영(맨 끝 처리 표). rev 2.2: chaosblade-res MEM_PRESSURE N/S(구현 중 역전파, 맨 끝). rev 2.3: 자원 self-test skip 범위 정정(REQ-134·137), 추적 매트릭스 상태 갱신(맨 끝). rev 2.4: 구현 리뷰 반영(맨 끝). rev 2.5: CI 결과로 pumba-stress `--inject-cgroup`(맨 끝).

## 표기 규약

- 단위·통합·Docker 테스트는 `@DisplayName("REQ-xxx: …")`로 REQ-ID를 참조한다.
- "실행 기록" REQ의 증거는 매트릭스 수용 테스트 칸에 적는다. 로컬이면 runId + `verifyReport: OK` 출력 + `verify-no-leaks.sh` 결과(`누수 0`), CI면 run URL이다.
- 메모리 단위 MB는 MiB(1,048,576바이트)다. 계산 결과는 MiB 단위로 반올림(half-up)하고, `bytes` 파라미터는 반올림한 MiB × 1,048,576이다.
- "N/S 셀"은 주입기가 그 장애 종류를 지원하지 않는 셀이다. 반복 수(attempts) 요구는 N/S 셀에 적용하지 않는다(2단계 REQ-075와 같다).
- "attempts = repeat"는 셀의 attempts 수가 설정 `runs[].repeat`의 그 시나리오 값(없으면 1)과 같다는 뜻이다. 반복 값은 시나리오마다 정해진 것이 아니라 각 설정의 `runs[].repeat`를 따른다(rev 2.4).

## 요구사항 목록

### A. 장애 대상·도메인·장애 종류

### REQ-107 — SERVICE 대상이 SPI 시그니처를 바꾸지 않고 주입기에 전달된다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given SERVICE 단위, When ScenarioRunner가 주입기를 부름, Then `FaultSpec.dependency() == Dependency.SERVICE`이고 지원 여부는 `supported(SERVICE)`로 판단한다.
  - Given CPU_SATURATE·DOWN_REFUSE를 선언한 command 주입기, Then `supported(SERVICE)` = {CPU_SATURATE}, `supported(DB)` = {DOWN_REFUSE}다(자원 종류는 SERVICE 대상에서만, 나머지는 의존성 대상에서만 지원).
  - Given `StackWiring.alias(SERVICE)` 또는 `proxyPort(SERVICE)`, Then IllegalArgumentException.
  - Given `Domain.SERVICE`, Then `viaSpi() == true`, `dependency() == Dependency.SERVICE`, `ScenarioId.defaults(SERVICE)`는 빈 목록, 모든 대상에서 `TargetConfig.hasDomain(SERVICE) == true`.
- 검증 레벨: Unit

### REQ-108 — SERVICE 대상의 치환 변수는 dep.* 없이 service·run·stack 변수만 준다
- 유형: Functional / 우선순위: Must
- 수용기준: Given SERVICE 대상, When `ChaosStack.vars(SERVICE)`, Then `chaos.service.container`·`chaos.service.port`·`chaos.run.id`·`chaos.stack.id`가 있고 `chaos.dep.*` 키는 없다.
- 검증 레벨: Unit

### REQ-109 — CPU_SATURATE·MEM_PRESSURE 장애 종류와 팩토리가 params를 싣는다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `FaultSpec.cpuSaturate(4)`, Then kind = CPU_SATURATE, dependency = SERVICE, params = {workers: 4}.
  - Given `FaultSpec.memPressure(335544320, 85, 683, 587)`, Then params = {bytes: 335544320, pct: 85, activeMb: 683, cleanMb: 587}.
- 검증 레벨: Unit

### REQ-110 — 새 치환 변수의 범위가 지켜진다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 장애 argv에 `${chaos.fault.workers|bytes|pct|activeMb|cleanMb}`, When 로드·치환, Then 로드 성공이고 FaultSpec params 값으로 치환된다.
  - Given stack 범위 훅 argv에 `${chaos.fault.bytes}`, Then ConfigException.
  - Given 장애 argv 또는 훅 argv에 `${chaos.db.kind}`, Then 대상 DbKind가 `mysql` 또는 `postgres`로 치환된다.
- 검증 레벨: Unit

### REQ-111 — Toxiproxy는 자원 장애 종류를 지원한다고 광고하지 않는다
- 유형: Functional / 우선순위: Must
- 설명: 지원 집합이 "CALL_ERROR를 뺀 전부"에서 명시 집합으로 바뀐다(동작 변경).
- 수용기준:
  - Given `ToxiproxyInjector.supported(any)`와 `InjectorInfo`의 toxiproxy 집합, Then 정확히 {DOWN_REFUSE, DOWN_BLACKHOLE, LATENCY, RESET, TIMEOUT, BANDWIDTH}다.
  - Given toxiproxy에 CPU_SATURATE 주입, Then `UnsupportedFaultException`.
- 검증 레벨: Unit

### REQ-112 — 기존 설정 5개가 새 종류를 선언하고 계획을 유지한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `chaos-harness.yaml`, `config/ci-public.yaml`, `config/compare-petclinic.yaml`, `config/compare-authuser-local.yaml`, `src/test/resources/service-selftest-netem.yaml`, When `ConfigLoader.load`(각각), Then 모두 로드된다.
  - Then 루트의 계획 키는 `report-fixtures/baseline-keys.txt`와 같다. ci-public·authuser·netem selftest의 계획 키는 3단계 이전 스냅샷(새 고정 파일)과 같다. compare-petclinic의 계획 키는 2단계 스냅샷을 모두 포함하는 상위집합이다.
  - Given 새 FaultKind를 선언하지 않은 command 주입기, Then ConfigException.
- 검증 레벨: Unit

### REQ-113 — `wiring.SERVICE` 설정은 거부된다
- 유형: Functional / 우선순위: Should
- 수용기준: Given runs의 wiring에 SERVICE 키, When 로드, Then ConfigException.
- 검증 레벨: Unit

### B. 계획·셀 키·기존 리포트 보존

### REQ-114 — SERVICE 단위는 wiring NA이고 셀 키는 주입기별로 구분된다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 주입기 4종 × R1, When `RunPlanner.plan()`, Then 단위 wiring = NA이고 셀 키 `<injector>|n/a|SERVICE|<target>|R1` 4개가 서로 다르다.
  - Given SERVICE 시도의 journal 행, Then `domain = "SERVICE"`, `wiring = "n/a"`이고 `ReportVerifier.rowsFor`가 그 셀과 매칭한다.
- 검증 레벨: Unit

### REQ-115 — 1단계 루트·ci-public 계획의 skipped와 루트 리포트 측정식이 유지된다
- 유형: Non-functional / 우선순위: Must
- 수용기준:
  - Given 루트·ci-public 설정, When `RunPlanner.skipped()`, Then 3단계 이전 값과 정확히 같다(루트 = 빈 목록, ci-public = 기존 목록). "SERVICE 대상 0건"이 없다.
  - Given 루트 설정, When `chaosReport` → `verifyReport`, Then 81셀, INVALID 0, `verifyReport: OK`, `meta.json.skipped` 동일. 직전 runId 대비 판정 변화가 있으면 `docs/reports/notes.md`에 기록한다(2단계 REQ-101과 같은 측정식).
- 검증 레벨: Unit + E2E(실행 기록)

### REQ-116 — SERVICE 단위의 스택은 DB를 direct로 배선한다
- 유형: Functional / 우선순위: Should
- 수용기준: Given SERVICE 단위, When `ScenarioClassSupport.execute`, Then 스택 wiring 맵이 `{DB: DIRECT}`다.
- 검증 레벨: Unit

### C. 시나리오와 판정

### REQ-117 — S8(300ms 지연)의 정의와 판정
- 유형: Functional / 우선순위: Must
- 수용기준: Given S8, Then 아래가 모두 성립한다.
  - 라벨 `S8 latency+300ms`, FaultSpec = `latency(DB, 300)`, 프로브 15초.
  - minMet = 응답, idealMet = 응답 & HTTP 상태 < 500.
  - 경계 표식 기준 = 13.5초(15초의 90%).
  - `ScenarioId.defaults(DB)`에 없다.
- 검증 레벨: Unit

### REQ-118 — R1(CPU 포화)의 정의와 판정
- 유형: Functional / 우선순위: Must
- 수용기준: Given R1, Then 아래가 모두 성립한다.
  - 라벨 `R1 cpu-saturate`, 시도마다 `throttleCpu(100)` → `cpuSaturate(4)` → 프로브 15초.
  - minMet = 응답, idealMet = 응답 & 응답 시간 < 1,000ms.
  - 경계 표식 기준 13.5초, 기본 집합에 없다.
- 검증 레벨: Unit

### REQ-119 — R2(메모리 압박)의 정의, 점유량 계산과 판정
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given R2, Then 라벨 `R2 mem-pressure`, 제한 1024MB, 프로브 15초, minMet = 응답 & 사망 없음, idealMet = 응답 & 응답 시간 < 1,000ms, 기본 집합에 없다.
  - Given U0 = 491, Then bytes = 320MB, activeMb = 683, cleanMb = 587.
  - Given U0 = 768, Then bytes = 154MB, activeMb = 860, cleanMb = 814.
  - Given U0 = 769(여유 255 < 256), Then 시도는 INVALID("제한 하 여유 부족")이고 제한 원복이 실행된다.
- 검증 레벨: Unit

### REQ-120 — 자원 시도의 순서와 finally 원복
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 정상 시도, Then 순서가 상태 기록 → 제한 → 무부하 측정 → inject → 사망 검사 → verifyActive → 사망 검사 → 프로브 → 사망 검사·관측 → recover → verifyClean(제한 유지) → 제한 원복 → 최종 사망 검사 → 기준선 대기(30초)다.
  - Given inject 예외, verifyActive 예외, 프로브 예외, 인터럽트 중 하나, Then recover와 제한 원복이 실행되고 인터럽트 표식은 원복 후 다시 세워진다.
  - Given 제한 원복 실패, Then 2단계 REQ-079 경로를 따른다: 그 시점까지의 시도만 기록하고, 스택을 버리고, 단위의 남은 시나리오는 INVALID(선행 원복 실패)다.
- 검증 레벨: Unit(가짜 env) + Docker E2E

### REQ-121 — 컨테이너 사망은 다른 판정보다 우선하는 RED다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - 사망 판정 기준: `Running = false`이거나 `StartedAt`·`RestartCount`가 시도 시작값과 다르다. `State.OOMKilled` 단독으로는 사망이 아니다.
  - Given inject 뒤 어느 사망 검사(최종 검사 포함)에서든 사망, Then 그 시도는 RED(증거 "컨테이너 사망")다. 응답 판정·부하 소실 판정보다 우선한다.
  - Given inject 예외 & 사망, Then RED. Given inject 예외 & 생존, Then INVALID(주입 실패).
  - Given 사망 시도, Then 재기동 뒤 120초 안에 기준선 복귀를 기다리고, 다음 시도가 이어진다.
- 검증 레벨: Unit(가짜 env)

### REQ-122 — 사망 시도의 journal 행이 검증 규칙을 만족한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 사망 시도, Then journal 1행에 `died: true`가 있고, verifyActive는 실행했으면 그 값, 아니면 UNVERIFIED다. verifyClean은 재기동 뒤 실제로 실행한 값이다.
  - Given 사망 행의 verifyClean = INACTIVE이고 행 수 = 판정 시도 수, Then `ReportVerifier` journal 위반 0.
  - Given 사망 행의 verifyClean ≠ INACTIVE, Then 위반.
- 검증 레벨: Unit

### REQ-123 — 생존 상태에서 프로브 직후 부하가 사라졌으면 INVALID다
- 유형: Functional / 우선순위: Must
- 수용기준: Given 컨테이너 생존이고 verifyActive 통과 후 프로브 직후 관측이 CPU < 80%(R1) 또는 메모리 < activeMb(R2), Then 그 시도는 INVALID("부하 소실")다.
- 검증 레벨: Unit(가짜 env)

### REQ-124 — 자원·S8 판정 증거의 형식이 검증된다
- 유형: Functional / 우선순위: Should
- 수용기준:
  - Given 프로브를 실행한 R1/R2 시도, Then 증거는 기존 HTTP 형식 뒤에 `부하 CPU <n>%` 또는 `메모리 <m>/<limit>MB`가 붙는다. 셀 스키마는 그대로다.
  - Given 사망 시도, Then 증거는 `컨테이너 사망(<단계>)`로 시작한다(단계 = inject|verify|probe|final). 부하 접미는 없다.
  - Given S8·R1·R2 셀의 증거가 HTTP 형식도 사망 형식도 아님(빈 문자열 포함), Then `ReportVerifier` 증거 검사 위반. 사망 형식 RED 셀은 위반이 아니다.
- 검증 레벨: Unit

### REQ-152 — ReportVerifier는 지원 집합을 셀의 도메인 대상으로 계산한다
- 유형: Functional / 우선순위: Must
- 수용기준: Given CPU_SATURATE만 선언한 command 주입기(REQ-107의 대상별 지원 규칙), When SERVICE 셀(PASS/RED)과 DB 셀(N/S)을 검증, Then 위반 0. `supported(DB)` 하나로 계산하는 현재 구현에서는 SERVICE 셀이 "미지원인데 판정됨" 위반이 되는 픽스처로 회귀를 막는다.
- 검증 레벨: Unit

### D. 자원 장애 확인(verify)

### REQ-125 — observe-load.sh는 모드별로 active/clean을 판정한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `expect-active`, 임계값 이상 2회 연속, Then `active`. 25초 안에 못 보면 `clean`.
  - Given `expect-clean`, 임계값 미만 3회 연속, Then `clean`. 25초 안에 못 보면 `active`.
  - Given 컨테이너 없음·정지, Then `clean`.
  - cpu 임계값은 제한 대비 %, mem 임계값은 MB다.
- 검증 레벨: Unit(가짜 docker 셸)

### REQ-126 — verifyCleanCommand argv와 출력 해석
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `verifyCleanCommand` 있음, When `CommandInjector.verifyClean`, Then 그 argv를 실행한다.
  - Given 없음, Then 기존처럼 `verify` argv를 쓴다.
  - 출력 해석은 현재 verifyClean 경로(2단계 REQ-086)와 같다: exit 0이고 stdout = `verifyCleanExpect`이면 INACTIVE, 그 밖의 출력이나 non-zero는 ACTIVE다.
  - Given `verifyCleanCommand`는 있고 `verifyCleanExpect`가 없음, Then ConfigException.
- 검증 레벨: Unit

### E. 도구 어댑터

### REQ-127 — SERVICE 주입기 × 종류별 기대 결과를 실제 스택에서 확인한다
- 유형: Functional / 우선순위: Must
- 수용기준: Given petclinic 서비스 스택(제한 적용), When 각 조합을 self-test, Then 아래 기대 결과가 나오고 테스트 뒤 보조 컨테이너를 포함한 누수 0이다.

| 주입기 | CPU_SATURATE | MEM_PRESSURE |
|---|---|---|
| shell-stress | active → HTTP 상태 < 500 → recover → clean | 같다 |
| stress-ng | 같다 | 같다 |
| chaosblade-res | 같다 | `unsupported`(N/S, rev 2.2). `--mem-percent`가 호스트 전체 사용률 목표라 바이트 목표를 맞출 수 없다. self-test 대상이 아니다 |
| pumba-stress | §5.6 확인 결과 CI에서 지원이면 위와 같다. 미지원이면 `unsupported`(N/S)이고 self-test 대상이 아니다. 로컬에서는 지원으로 확인됐고 CI 확인은 REQ-140 실행에서 나온다(rev 2.4) | 같다 |

- 검증 레벨: Docker E2E (`ResourceInjectorSelfTest#injectorKindOnServiceStack`)

### REQ-128 — 부하를 만들지 않는 주입기는 INVALID가 된다
- 유형: Functional / 우선순위: Must
- 수용기준: Given inject exit 0인 무동작 SERVICE 주입기(`src/test/resources/resource-selftest.yaml`), When R1 시도 1회, Then INVALID(verifyActive=INACTIVE).
- 검증 레벨: Docker E2E

### REQ-129 — 실패·사망 경로 뒤에도 자원 제한과 컨테이너 상태가 원복된다
- 유형: Functional / 우선순위: Must
- 수용기준: Given 주입 실패(non-zero), verify 예외, 사망(PID 1 종료) 경로 각각, When 시도 종료, Then CPU 쿼터 −1, 메모리 2GiB(완화값), 컨테이너 running이다.
- 검증 레벨: Docker E2E (`ResourceLimitRestoreSelfTest#limitsRestoredOnFailurePaths`)

### REQ-130 — 컨테이너를 죽이는 R2 실행도 완결된다
- 유형: Functional / 우선순위: Must
- 수용기준: Given inject가 PID 1을 종료시키는 가짜 주입기(`docker kill`, 사망 경로 검증용) × R2 × 3회, `resource-selftest.yaml`로 만든 전용 임시 run 디렉터리, When 실행 후 `ReportVerifier.verify(runDir, cfg)`, Then 아래가 모두 성립한다.
  - attempts 3개가 모두 RED다.
  - INVALID 0이다.
  - 위반 목록이 비어 있다.
- 검증 레벨: Docker E2E (`ResourceLimitRestoreSelfTest#deathAttemptsAreRedAndRunVerifies`)

### REQ-131 — 어댑터 공통 규약
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 대상 컨테이너 없음·정지, When 각 SERVICE 어댑터 `recover`, Then exit 0이다.
  - Given 이전 inject의 PID 파일이 남아 있음, When inject, Then PID 파일을 새로 쓴다(이전 내용은 정리 대상으로 먼저 처리).
  - Given recover, Then kill 전에 각 PID의 `/proc/<pid>/cmdline`이 그 도구의 표식을 포함하는지 확인하고, 아니면 kill하지 않는다(재기동 뒤 PID 재사용 방지).
  - Given recover를 두 번, Then 두 번 모두 exit 0이다.
  - Given 도구 명령 실패, Then non-zero이고 stderr에 진단 메시지가 있다.
- 검증 레벨: Unit(`AdapterScriptTest`, 가짜 docker 셸)

### REQ-132 — 어댑터는 파라미터를 도구 인자로 조립한다
- 유형: Functional / 우선순위: Must
- 수용기준: Given workers=4, bytes=N, pct=85, Then 아래 인자가 조립된다.
  - shell-stress: 루프 4개.
  - chaosblade-res: `blade create cpu fullload --cpu-count 4 --cpu-percent 100`, `blade create mem load --mode ram --mem-percent 85`(mem 경로는 스크립트에 남기되 비교 설정에서는 N/S, rev 2.2).
  - stress-ng: `--cpu 4 --cpu-load 100 --timeout 120s`, `--vm 1 --vm-bytes N --vm-keep --timeout 120s`.
  - pumba-stress: `--duration 120s`와 `--stressors` 인자.
  - SERVICE 주입기 설정: `verifyMode: independent`, 장애 종류별 `timeoutSeconds: 60`.
- 검증 레벨: Unit(`AdapterScriptTest`, `HarnessConfigTest`)

### REQ-133 — 자원 도구의 바이너리·이미지가 tools.lock에 고정된다
- 유형: Non-functional / 우선순위: Must
- 수용기준: Given `ToolsLockTest`, Then 아래 값이 tools.lock과 Dockerfile·스크립트에서 일치하고, 새 Dockerfile 4개와 새 어댑터 스크립트가 파일별 최소 개수 표에 있다.
  - stress-ng 이미지, pumba stress 이미지(별개 키)
  - temurin 8/23 JDK
  - CM4SB 2.7.2/3.2.2
  - spring-instrument 5.3.31/6.2.1
- 검증 레벨: Unit

### REQ-134 — self-test 열거가 모드별로 분리된다
- 유형: Functional / 우선순위: Must
- 수용기준: Given `selfTest: resource` 주입기, Then `ResourceInjectorSelfTest`만 열거하고 `ServiceInjectorSelfTest`는 열거하지 않는다. `selfTest: service`는 반대다. 새 Docker self-test 클래스 `ResourceInjectorSelfTest`·`ResourceLimitRestoreSelfTest`는 `ServiceSelfTest` 태그다. `-Pchaos.config` 설정에 `selfTest: resource` 주입기가 없으면 설정 주입기를 열거하는 REQ-127 테스트(`ResourceInjectorSelfTest#injectorKindOnServiceStack`)만 Assumption skip 1건으로 보인다. REQ-128~130 테스트는 `-Pchaos.config`와 무관하게 `src/test/resources/resource-selftest.yaml`을 직접 로드해 항상 돈다. 그래서 어느 설정의 `serviceSelfTest`든 petclinic 이미지(`chaos-petclinic:local`)가 있어야 한다(rev 2.3). 이미지가 없거나 오래됐으면 REQ-128~130은 skip되지 않고 실패한다(rev 2.4).
- 검증 레벨: Unit(`SelfTestEnumerationTest`) + Docker E2E(REQ-137 실행 기록)

### REQ-135 — Pumba stress 확인 결과가 결정 기록에 남는다
- 유형: Functional / 우선순위: Should
- 수용기준: Given `docs/tool-comparison/decisions.md`, Then 설계 §5.6의 확인 항목 5개 × (로컬, CI) 결과 표와 설정 결정(지원 / N/S / 로컬 제외)이 있다. `DocDriftTest`가 그 표의 5개 행 존재를 단언한다.
- 검증 레벨: Unit(`DocDriftTest`)

### REQ-153 — 라벨 없는 Pumba stress 보조 컨테이너도 정리·검출된다
- 유형: Functional / 우선순위: Should
- 설명: §5.6에서 보조 컨테이너에 라벨을 붙일 수 없다고 확인된 경우에만 구현한다. 라벨을 붙일 수 있으면 기존 라벨 검사로 충족되며, 그 사실을 decisions.md에 남기고 이 REQ는 🔵(불필요)로 둔다.
- 수용기준: Given 라벨 없는 stress 보조 컨테이너가 남음, When `HelperSweeper` 정리와 `verify-no-leaks.sh --stress-image`, Then 정리되고, 정리 전에는 검출(non-zero)된다.
- 검증 레벨: Docker E2E(`HelperSweepSelfTest`) + 계약 스크립트

### F. tainted 대상

### REQ-136 — chaosblade-jvm.sh는 db.kind로 JDBC 대상 클래스를 고른다
- 유형: Functional / 우선순위: Must
- 수용기준: Given `mysql`, Then `com.mysql.cj.jdbc.ClientPreparedStatement`. Given `postgres`, Then `org.postgresql.jdbc.PgPreparedStatement`. Given 다른 값, Then non-zero + 진단. `compare-petclinic.yaml`의 chaosblade-jvm argv가 `${chaos.db.kind}`를 넘긴다.
- 검증 레벨: Unit(`AdapterScriptTest`, `HarnessConfigTest`)

### REQ-137 — tainted 변형 4개에서 앱 내부 도구가 self-test를 통과한다
- 유형: Functional / 우선순위: Must
- 수용기준: Given `config/compare-community.yaml`·`compare-analytics.yaml`, 그리고 최신 `chaos-petclinic:local`(먼저 petclinic 설정으로 `buildImages`를 실행, rev 2.4), When 각각 `buildImages` → `serviceSelfTest`, Then `ServiceInjectorSelfTest`의 cm4sb·chaosblade-jvm 항목이 각 대상에서 PASSED, 자원 주입기 self-test(REQ-127)는 skip, 자원 러너 self-test(REQ-128~130)는 PASSED, 누수 0(rev 2.3).
- 검증 레벨: Docker E2E(실행 기록, 로컬)

### REQ-138 — 비교 매트릭스 표 1은 (설정, 주입기)마다 버전·unit을 표시한다
- 유형: Functional / 우선순위: Must
- 수용기준: Given cm4sb가 petclinic(4.0.0)·community(2.7.2)·analytics(3.2.2) 설정에 있음, When 렌더링, Then 표 1에 "설정" 열과 세 행이 각자의 버전·unit으로 나온다.
- 검증 레벨: Unit(`ComparisonRendererTest`)

### REQ-146 — 비교 설정의 구성이 설계와 같다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `compare-petclinic.yaml`, When `RunPlanner.plan()`, Then 아래 셀이 반복 3으로 계획된다.
    - S8 × 지연 주입기 6종(toxiproxy, netem, pumba, chaosblade-net, chaosblade-jvm, cm4sb)
    - R1·R2 × SERVICE 주입기 4종(N/S 포함). 측정 셀은 R1 4종, R2 3종이다(chaosblade-res × R2는 N/S, rev 2.2). SERVICE 단위의 시나리오 순서는 R1 → R2로 고정한다(R2 사망 뒤 재기동된 JVM이 R1을 오염시키지 않게)
  - Given `compare-community.yaml`·`compare-analytics.yaml`, Then 아래가 성립한다.
    - 대상은 각 1개이고, 주입기는 toxiproxy·cm4sb·chaosblade-jvm이다.
    - 시나리오 {S0, S2, S4, S7, S8}를 계획하고 S2·S4·S7·S8은 repeat 3이다.
    - `cellStore`는 `docs/reports/compare-cells.json`이다.
    - cm4sb·chaosblade-jvm의 `selfTestTarget`은 그 대상이다.
- 검증 레벨: Unit(`RunPlannerTest`)

### G. 비교 실행

### REQ-139 — petclinic 비교 실행(S8·R1·R2 포함)이 완결된다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `config/compare-petclinic.yaml`, When `buildImages` → `serviceSelfTest` → `compareReport`, Then 아래가 모두 성립한다.
    - N/S가 아닌 계획 셀 전부 attempts = repeat이다.
    - INVALID 0이다.
    - `verifyReport: OK`이고 누수 0이다.
  - 처리 규칙:
    - INVALID 시도가 하나라도 있는 (주입기, 종류)는 원인을 분류한다(부하 소실, 여유 부족, verifyActive=INACTIVE, 하니스 오류).
    - 하니스 결함이면 고치고 다시 실행한다.
    - 도구 한계면 그 종류를 `unsupported`로 내리고 decisions.md에 기록한 뒤 다시 실행한다.
    - 일시적이면 최대 2회까지 다시 실행한다.
    - R2 점유 계수(0.6)를 바꾸면 REQ-119와 설계 §5.3에 역전파한다.
    - CI에서만 동작하는 주입기는 로컬 실행에서 `config/local/compare-petclinic-local.yaml`(렌더러 입력 패턴 `config/compare-*.yaml` 밖)로 제외해 돌리고, 그 주입기의 증거는 CI run(REQ-140)으로 인정한다.
- 검증 레벨: E2E(실행 기록, 로컬)

### REQ-140 — CI 비교 job이 S8·R1·R2를 포함해 green이다
- 유형: Functional / 우선순위: Must
- 수용기준: Given PR 라벨 `run-compare`, When `compare.yml`, Then self-test·비교 실행·누수 검증 단계가 green이고 180분 안에 끝난다.
- 검증 레벨: E2E(CI 실행 기록)

### REQ-141 — tainted 비교 실행이 완결된다
- 유형: Functional / 우선순위: Must
- 수용기준: Given `compare-community.yaml`·`compare-analytics.yaml`, When 각각 `compareReport`, Then 아래가 모두 성립한다. 처리 규칙은 REQ-139와 같다.
  - N/S가 아닌 셀 attempts = repeat
  - INVALID 0
  - `verifyReport: OK`
  - 누수 0
- 검증 레벨: E2E(실행 기록, 로컬)

### REQ-142 — auth-user 비교 실행이 완결된다(2단계 REQ-103 종결)
- 유형: Functional / 우선순위: Should
- 수용기준: Given `compare-authuser-local.yaml`, When `compareReport`, Then N/S가 아닌 셀 attempts = repeat(S1b·S2는 3), INVALID 0, `verifyReport: OK`, 누수 0. 결과가 매트릭스에 반영되고 2단계 매트릭스의 REQ-103 행이 🟢로 갱신된다.
- 검증 레벨: E2E(실행 기록, 로컬)

### REQ-143 — SERVICE 단위가 셀로 실행된다
- 유형: Functional / 우선순위: Must
- 수용기준: Given SERVICE 단위가 계획된 설정, When `chaosReport`, Then `ServiceResourceScenarioTest`가 단위를 소비해 계획된 R1/R2 셀이 모두 생긴다(`verifyReport` ① 위반 0).
- 검증 레벨: E2E(REQ-139 실행 기록에 포함)

### H. 문서·CI·게이트

### REQ-144 — matrix.md에 SERVICE 도메인 행과 S8 행이 있다
- 유형: Functional / 우선순위: Must
- 수용기준: Given 커밋된 `docs/tool-comparison/matrix.md`, Then `matrixMatchesRender`가 통과하고 표 2에 도메인 열이 `SERVICE`인 R1·R2 행과 S8 행이 있다(렌더러는 도메인을 열로 표시하며 별도 섹션을 만들지 않는다). 자원 도구 열은 `shell-stress`, `chaosblade-res`, `stress-ng`, `pumba-stress` 순서다(rev 2.4).
- 검증 레벨: Unit(`DocDriftTest`, `ComparisonRendererTest`)

### REQ-148 — usage-notes.md에 새 도구 4개 항목이 있다
- 유형: Functional / 우선순위: Must
- 수용기준: Given `docs/tool-comparison/usage-notes.md`, Then 필수 절 검사 대상 도구가 8개에서 12개(shell-stress, chaosblade-res, stress-ng, pumba-stress 추가)로 늘고 각 도구 절이 있다. 제한을 JVM 기동 뒤에 거는 한계 문장과, R2에서 사망 뒤 재기동된 JVM은 제한을 보고 힙을 다시 잡으므로 같은 셀의 다음 시도가 다른 구성의 JVM을 잰다는 한계 문장이 있다.
- 검증 레벨: Unit(`DocDriftTest`)

### REQ-149 — decisions.md에 D-31 이후 결정이 있다
- 유형: Functional / 우선순위: Must
- 수용기준: Given `docs/tool-comparison/decisions.md`, Then D-31~D-38 표 행(`| D-31 |` 형식)이 있다.
- 검증 레벨: Unit(`DocDriftTest`)

### REQ-150 — selection-guide.md가 3단계 결론을 셀 키로 인용한다
- 유형: Functional / 우선순위: Must
- 수용기준: Given `docs/tool-comparison/selection-guide.md`, Then 자원 장애(R1·R2), 짧은 지연(S8), tainted 앱 내부 도구 결론이 있다. 인용한 셀 키가 비교 저장소에 실재한다. 셀 키 정규식이 `R` 접두사를 받는다.
- 검증 레벨: Unit(`DocDriftTest`)

### REQ-151 — docs/tool-comparison/README.md에 로컬 전용 실행 절차가 있다
- 유형: Functional / 우선순위: Must
- 수용기준: Given `docs/tool-comparison/README.md`, Then `compare-community.yaml`, `compare-analytics.yaml`, `compare-authuser-local.yaml` 실행 명령(`buildImages` → `serviceSelfTest` → `compareReport`)과 갱신 절차가 있다.
- 검증 레벨: Unit(`DocDriftTest`)

### REQ-145 — compare.yml self-test 단계 이름이 계약으로 고정된다
- 유형: Functional / 우선순위: Should
- 수용기준: Given `compare.yml`, Then self-test 단계 이름이 정확히 "서비스 스택 self-test"이고, 두 누수 검증 단계가 모두 `scripts/verify-no-leaks.sh --all-labels --tc-image --stress-image`를 실행하며, `WorkflowContractTest`에 이 이름과 플래그를 단언하는 검사가 추가되어 통과한다(rev 2.4).
- 검증 레벨: Unit

### REQ-147 — 새 단위 테스트 클래스가 게이트 기대 목록에 있다
- 유형: Non-functional / 우선순위: Must
- 수용기준: Given `build.gradle`의 `gateExpectedClasses`, Then 3단계에서 새로 만든 `test` 태스크 대상 클래스(예: `ObserveLoadScriptTest`, `ResourceBudgetTest`)가 모두 있고 `verifyGateCoverage: OK`다. `@ChaosScenario`·`ServiceSelfTest` 태그 클래스는 대상이 아니다.
- 검증 레벨: Unit(게이트)

## 추적 매트릭스

| REQ-ID | 요구사항 | 수용 테스트 | Level | Status |
|---|---|---|---|---|
| REQ-107 | SERVICE 대상 SPI 보존 | `StackWiringTest`, `HarnessConfigTest`, `CommandInjectorTest`, `ScenarioRunnerTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-108 | SERVICE 치환 변수 | `ChaosStackEnvTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-109 | 자원 FaultKind·팩토리 | `FaultSpecTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-110 | 새 치환 변수 범위 | `HarnessConfigTest`, `CommandInjectorTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-111 | Toxiproxy 명시 지원 집합 | `ToxiproxyInjectorTest`, `InjectorInfoTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-112 | 기존 설정 로드·계획 유지 | `HarnessConfigTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-113 | wiring.SERVICE 거부 | `HarnessConfigTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-114 | SERVICE 단위·셀 키·journal 매칭 | `RunPlannerTest`, `ReportVerifierTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-115 | skipped·루트 리포트 유지 | `RunPlannerTest` + 루트 `chaosReport`/`verifyReport` 실행 기록 — 루트 run `20261201-221101-89da` verifyReport OK, 81셀(키 집합 동일), INVALID 0, `meta.json.skipped` = [] 동일, 변화 1셀(analytics S4 경계) notes.md 기록, 누수 0 | Unit+E2E | 🟢 green (Task 10) |
| REQ-116 | SERVICE direct 배선 | `ScenarioClassSupportTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-117 | S8 정의·판정 | `ScenarioJudgeTest`, `ScenarioIdTest`, `ScenarioRunnerTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-118 | R1 정의·판정 | `ScenarioRunnerTest`, `ScenarioIdTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-119 | R2 정의·점유량 | `ResourceBudgetTest`, `ScenarioRunnerTest`, `LoadParseTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-120 | 자원 시도 순서·finally | `ScenarioRunnerTest`; E2E는 간접(REQ-129·130의 `ResourceLimitRestoreSelfTest`) | Unit+E2E | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-121 | 사망 = RED 우선 | `ScenarioRunnerTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-122 | 사망 journal 행 | `ScenarioRunnerTest`(`#deathJournalRow`, `#finalDeathRechecksCleanAfterRestart`), `ReportVerifierTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-123 | 부하 소실 INVALID | `ScenarioRunnerTest`, `LoadParseTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-124 | 증거 형식 | `ScenarioRunnerTest`, `ReportVerifierTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-152 | 도메인별 지원 집합 검증 | `ReportVerifierTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-125 | observe-load 모드 | `ObserveLoadScriptTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-126 | verifyCleanCommand | `CommandInjectorTest`, `HarnessConfigTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-127 | 주입기 × 종류 기대 결과 | `ResourceInjectorSelfTest#injectorKindOnServiceStack` (지원 7조합 + chaosblade-res MEM N/S 확인) | Docker E2E | 🟢 green (Task 9, petclinic serviceSelfTest; rev 2.5 `--inject-cgroup` 뒤 재실행 8조합 PASSED, run `20261202-004001-bdca`의 pumba-stress R1·R2가 이 어댑터). pumba-stress 지원은 로컬 확인, CI 확인: https://github.com/baekchangjoon/spring-chaos-harness/actions/runs/46692144558에서 pumba-stress CPU·MEM PASSED |
| REQ-128 | 무동작 주입기 INVALID | `ResourceInjectorSelfTest#noOpInjectorIsInvalid` | Docker E2E | 🟢 green (Task 8, serviceSelfTest) |
| REQ-129 | 실패 경로 제한 원복 | `ResourceLimitRestoreSelfTest#limitsRestoredOnFailurePaths` [failing, verify-error, killer] | Docker E2E | 🟢 green (Task 8, serviceSelfTest) |
| REQ-130 | 사망 실행 완결 | `ResourceLimitRestoreSelfTest#deathAttemptsAreRedAndRunVerifies` | Docker E2E | 🟢 green (Task 8, serviceSelfTest) |
| REQ-131 | 어댑터 공통 규약 | `AdapterScriptTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-132 | 어댑터 인자 조립 | `AdapterScriptTest`, `HarnessConfigTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0; rev 2.5: `AdapterScriptTest#resourceAdapterArgs`가 pumba-stress의 `--inject-cgroup`을 단언, red-first 확인, run `20261202-004001-bdca`) |
| REQ-133 | tools.lock 고정 | `ToolsLockTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-134 | self-test 모드 분리 | `SelfTestEnumerationTest`, `HarnessConfigTest` + REQ-137 실행 기록 | Unit + Docker E2E(REQ-137 실행 기록) | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-135 | Pumba 확인 기록 | `DocDriftTest#decisionsHavePumbaStressTable`(표 행·CI 열 채움) + REQ-140 실행(CI 열) | Unit | 🟢 green (CI 열: https://github.com/baekchangjoon/spring-chaos-harness/actions/runs/46692144558) |
| REQ-153 | 라벨 없는 stress 보조 정리 | `HelperSweepSelfTest#stressHelperByPumbaLabels`, `#shutdownCleanupRemovesStressHelpers`, `HelperSweeperTest#shutdownSweepIncludesStressHelpersOfRunContainers`, `verify-build-contracts.sh` 7b(`--stress-image` 양성·음성) | Docker E2E | 🟢 green (Task 8; 라벨 불가 확인으로 발동) |
| REQ-136 | db.kind 클래스 선택 | `AdapterScriptTest`, `HarnessConfigTest` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-137 | tainted self-test | `serviceSelfTest` × 2 실행 기록 | Docker E2E | 🟢 green (Task 9, community·analytics: `ServiceInjectorSelfTest` [cm4sb]·[chaosblade-jvm] PASSED, REQ-127 SKIPPED 1건, REQ-128·129×3·130 PASSED, 누수 0) |
| REQ-138 | 표 1 설정 열 | `ComparisonRendererTest#table1PerConfigInjectorRows` | Unit | 🟢 green (Task 9) |
| REQ-146 | 비교 설정 구성 | `RunPlannerTest#comparePetclinicPhase3Cells`, `#compareTaintedConfigs`, `#serviceUnitsOrderR1BeforeR2` | Unit | 🟢 green (Task 9) |
| REQ-139 | petclinic 비교 실행 | `compareReport` 실행 기록 — run `20261202-004001-bdca`(rev 2.5, pumba-stress `--inject-cgroup`) verifyReport OK, 70셀(PASS 28 / RED 17 / N/S 25), INVALID 시도 0, N/S 아닌 셀 attempts = repeat, 누수 0(`--all-labels --tc-image --stress-image`). 직전 run `20261201-212202-0b44`(PASS 29 / RED 16 / N/S 25) 대비 판정이 바뀐 셀은 netem S3 하나(notes.md) | E2E | 🟢 green (Task 10, rev 2.5 재실행) |
| REQ-140 | CI 비교 job | `compare.yml` run URL | E2E | 🟢 green (https://github.com/baekchangjoon/spring-chaos-harness/actions/runs/46692144558: serviceSelfTest 18 PASSED, compareReport 성공(S8·R1·R2 포함, CI run `20261201-164343-3d40`), 누수 0) |
| REQ-141 | tainted 비교 실행 | `compareReport` × 2 실행 기록 — community run `20261201-215924-6891`, analytics run `20261201-220532-fb86`: 각 verifyReport OK, 15셀(PASS 14 / N/S 1), INVALID 시도 0, attempts = repeat, 누수 0 | E2E | 🟢 green (Task 10) |
| REQ-142 | auth-user 비교 실행 | `compareReport` 실행 기록(최종 하니스 `6bbb757`) — run `20261201-231415-b18b` verifyReport OK, 40셀(PASS 16 / RED 12 / N/S 12), INVALID 시도 0, N/S 아닌 셀 attempts = repeat, 누수 0(`--all-labels --tc-image --stress-image`, 전후). 이전 run `20261201-132143-a08a`과 셀 판정 40개 모두 같음. 첫 재실행 `20261201-225820-3248`은 `pumba|direct|DB|auth-user|S1b` 시도 3 INVALID(pumba: 20s 안에 blackhole 미관측)로 verifyReport 실패 — REQ-139 처리 규칙의 일시적 분류로 1회 재실행. 2단계 매트릭스 REQ-103 🟢 갱신 | E2E | 🟢 green (rev 2.4 재실행) |
| REQ-143 | SERVICE 셀 실행 | REQ-139 실행 기록(`verifyReport` ①) — run `20261201-212202-0b44`에서 `ServiceResourceScenarioTest` 4단위 PASSED, R1×4·R2×4 셀 생성(R2 chaosblade-res N/S), verifyReport OK | E2E | 🟢 green (Task 10) |
| REQ-144 | matrix SERVICE·S8 행 | `DocDriftTest#matrixMatchesRender`, `DocDriftTest#matrixHasServiceAndS8Rows`, `ComparisonRendererTest#resourceInjectorColumnOrder` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-148 | usage-notes 12개 도구 | `DocDriftTest#usageNotesHaveRequiredSections`, `DocDriftTest#usageNotesHavePhase3ToolsAndLimits` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-149 | decisions D-31~38 | `DocDriftTest#decisionsHavePhase3Rows` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-150 | selection-guide 결론·셀 키 | `DocDriftTest#selectionGuideCitesExistingCells`, `DocDriftTest#selectionGuideCitesPhase3Cells` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-151 | README 로컬 절차 | `DocDriftTest#readmeHasLocalOnlyProcedure` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-145 | compare.yml 단계 이름 | `WorkflowContractTest#compareSelfTestStepNameAndStressLeakCheck` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |
| REQ-147 | 게이트 기대 목록 | `verifyGateCoverage` — 공개·루트 게이트 모두 `verifyGateCoverage: OK (49 classes)` | Unit | 🟢 green (Task 11: 공개 게이트 364/0, 루트 게이트 369/0) |

Coverage: 47/47 green (100%) — target 100% (대상: Must 40 + 미연기 Should 7). REQ-135·REQ-140과 REQ-127 pumba-stress CI 확인은 PR #5 라벨 run https://github.com/baekchangjoon/spring-chaos-harness/actions/runs/46692144558로 충족했다. Could 0, Won't 0. REQ-153은 조건부 Should였고 라벨을 붙일 수 없다고 확인돼 발동했다(분모에 포함).

수용 테스트 이름은 실제 클래스·메서드 이름으로 갱신함(rev 2.3).

## 리뷰 처리(rev 1 → rev 2)

리뷰어: Claude Fable 5.2(needs_revision), GPT 5.6 Sol(needs_revision), GLM-5(Gemini 슬롯 대체, approved_with_conditions).

| 지적 | 처리 |
|---|---|
| chaosblade-res MEM이 spike상 OOM이라 "통과" 요구가 불가능, INVALID 0과 충돌(Fable I1) | 반영: REQ-127 (주입기, 종류) 기대표, REQ-139 처리 규칙 |
| ReportVerifier는 verifyActive를 검사하지 않음(Fable I2) | 반영: REQ-122에서 그 기준 삭제, 설계 §5.3·§5.10 역전파 |
| 남은 시도 INVALID 채움이 REQ-079와 반대(Fable I3) | 반영: REQ-120을 REQ-079 경로로, 설계 역전파 |
| "확정 OOM" 비결정성, 검증 범위 불명(Fable I4) | 반영: REQ-130을 PID 1 종료 가짜 주입기 + 전용 run 디렉터리 `verify`로 |
| REQ-112 "키 불변"이 compare-petclinic에서 거짓(Fable I5) | 반영: 설정별 기준(동일/상위집합), 미선언 시 ConfigException |
| 비교 설정 구성 REQ 없음(Fable I6) | 반영: REQ-146 |
| 고아 계약(게이트 등록, journal 매칭, 인자·멱등, 보조 컨테이너, 변수 범위, 라벨·경계, 30초 대기)(Fable I7) | 반영: REQ-147·153 신설, REQ-107·110·114·117~120·131·132에 편입. §5.6 로컬 전용 설정은 REQ-139 처리 규칙과 decisions 기록(REQ-135)으로 다룬다 |
| 테스트 이름·DocDriftTest·WorkflowContractTest가 실제 검사와 불일치, REQ-144 비원자적(Fable I8, GPT) | 반영: `AdapterScriptTest`, REQ-144를 144·148~151로 분리, 각 단언 지정, REQ-145 단언 추가 |
| REQ-115 엄격 동일·verifyReport가 판정 동일성 미검사·ci-public 누락(Fable I9, GPT) | 반영: REQ-101 측정식, skipped 단위 단언에 ci-public 포함 |
| 실행 기록 증거 규약·누수·REQ-140 순서·REQ-103 갱신(Fable I10) | 반영: 표기 규약, DoD 예외, REQ-141·142 누수, REQ-103 갱신 |
| 단위·반올림·경계, 사망과 부하 소실 우선순위(Fable I11, GPT) | 반영: MiB·반올림 규약, REQ-119 수치 예 3개, REQ-121 우선순위 |
| N/S 셀에 attempts 3 요구(GPT critical) | 반영: 표기 규약과 REQ-139·141·142 "N/S가 아닌 셀" |
| finally recover 전 인터럽트 표식(GPT) | 반영: REQ-120, 설계 §5.3 |
| 최종 사망 검사 시점(GPT) | 반영: REQ-120 순서·REQ-121, 설계 §5.3 11-1 |
| R2 기본 집합 제외·hasDomain 누락(GPT) | 반영: REQ-119, REQ-107 |
| ReportVerifier 지원 집합이 DB 하나로 계산됨(GPT) | 반영: REQ-152, 설계 §5.10 |
| 증거 검사 대상에 S8·R1·R2 없음(GPT) | 반영: REQ-124 |
| 라벨 없는 stress 보조 컨테이너 누수 검출(GPT) | 반영: REQ-153(조건부) |
| verifyClean argv 출력 해석, 필드 이름이 verifyCleanExpect와 혼동(GPT, GLM) | 반영: `verifyCleanCommand`, REQ-126 해석 규칙 |
| "응답 < 500" 모호(GPT) | 반영: "HTTP 상태 < 500" |
| 클래스·enum·스크립트·tools.lock 키가 아직 없음(GLM critical 2, important 다수) | 거절: 3단계가 만들 대상이다. 요구사항명세는 앞으로의 상태를 기술한다 |
| Toxiproxy 동작 변경임을 명시(GLM) | 반영: REQ-111 설명 |

### rev 2 재리뷰(Fable) 처리(rev 2.1)

| 지적 | 처리 |
|---|---|
| I1 사망 RED 증거가 증거 검사와 충돌(critical) | 반영: REQ-124 사망 형식 `컨테이너 사망(<단계>)` 허용, 부하 접미는 프로브 실행 시도만 |
| I2 verifyClean 해석이 REQ-086과 다름 | 반영: 기존 해석 유지, `verifyCleanExpect` 없는 `verifyCleanCommand`는 ConfigException |
| I3 attempts 3이 설정 반복 수와 다름 | 반영: 표기 규약 "attempts = repeat", auth-user 설정에 repeat 추가 |
| I4 REQ-152 픽스처 불가 | 반영: REQ-107에 대상별 지원 규칙(자원 종류는 SERVICE만) |
| I5 설계에 남은 옛 문장 | 반영: 설계 §5.1·§5.10·§5.11·§6 수정(§10.3) |
| I6 부분 INVALID·로컬 전용 설정 | 반영: REQ-139 처리 규칙 |
| I7 사망 뒤 재기동 JVM 구성 차이 | 반영: 같은 컨테이너 유지, R1 → R2 순서 고정(REQ-146), 한계 문장(REQ-148) |
| I8 serviceSelfTest에서 자원 self-test가 petclinic 요구 | 반영: REQ-134 Assumption skip, REQ-137 기준 (rev 2.3에서 변경: REQ-127만 skip) |
| I9 정지 컨테이너의 PID 파일 | 반영: REQ-131 PID 파일 재작성·cmdline 확인 |
| I10 journal 필드명·decisions 형식 | 반영: `domain`, 표 행 |

## 구현 중 역전파(rev 2.2)

| 사유 | 처리 |
|---|---|
| Task 9 self-test에서 chaosblade-res MEM_PRESSURE가 verifyActive INACTIVE(stressor만 OOM-kill). 측정 결과 blade 1.8.2 `mem load --mode ram --mem-percent P`는 P% 할당이 아니라 호스트 MemTotal 기준 사용률 목표로 채운다(32GB 호스트, 사용 약 1.35GB, 1024m 제한: 1%·2% → +0MiB, 5% → 약 +700MiB, 6% → 약 +955MiB). blade가 채울 양을 계산하는 정확한 규칙은 확인하지 못했다. 결과는 호스트 사용량에 따라 0부터 한도 초과까지 달라지고 1% 단위(약 320MiB)로만 조절되어 바이트 목표(약 320MiB)를 맞출 수 없다. inject 시점 `/proc/meminfo`로 P를 계산하는 어댑터는 해상도 부족과 안정적이지 않은 호스트 사용량 때문에 채택하지 않았다(rev 2.4 문구 정정) | 반영: chaosblade-res는 MEM_PRESSURE를 `unsupported`(N/S)로 선언(도구 한계, INVALID 셀이 아니다). REQ-127 기대표, REQ-146 측정 셀 수(R2 3종) 갱신. 측정표는 decisions.md "3단계 확인 기록: ChaosBlade mem-percent" |

## 문서 태스크에서 정정(rev 2.3)

| 항목 | 처리 |
|---|---|
| REQ-134·137 문구가 자원 self-test 두 클래스 모두 skip한다고 적음 | 정정: 설정 주입기를 열거하는 REQ-127 테스트만 skip, REQ-128~130은 `resource-selftest.yaml`로 항상 실행(구현 Ruling, 설계 rev 3.4 §10.5) |
| 추적 매트릭스의 단위 REQ가 🔴 planned로 남음 | 갱신: 공개 게이트 결과에서 각 REQ-ID를 `@DisplayName`에 단 통과 테스트를 대조해 🟢로 바꾸고, 수용 테스트 칸을 실제 클래스·메서드 이름으로 고침 |

## 구현 리뷰 반영(rev 2.4)

| 항목 | 처리 |
|---|---|
| REQ-135 CI 열이 비어 있는데 🟢 | 🔴 planned로 되돌림. DoD 예외를 REQ-140 + REQ-135 CI 열 + REQ-127 pumba-stress CI 확인으로 넓힘. CI에서 pumba-stress가 실패하면 N/S 선언 → REQ-139 처리 규칙대로 재실행 → 라벨 run 재실행. Coverage 45/47 |
| REQ-142 증거가 리뷰 전 하니스로 만든 run | 최종 하니스로 auth-user 비교 실행을 다시 하고 새 runId와 증거로 교체 |
| REQ-145 수용기준에 누수 단계 플래그 없음 | 두 누수 단계가 `--all-labels --tc-image --stress-image`를 쓴다고 명시 |
| REQ-144 열 순서 | 자원 도구 열 순서를 수용기준에 더하고 `ComparisonRendererTest#resourceInjectorColumnOrder`(red-first 확인: 순서 목록을 빼면 실패)를 추가 |
| REQ-137·134 petclinic 이미지 전제 | REQ-137 Given에 최신 `chaos-petclinic:local` 추가, REQ-134에 이미지가 없거나 오래되면 REQ-128~130이 실패(skip 아님)한다고 명시, 검증 레벨에 REQ-137 실행 기록 추가 |
| REQ-137 증거 | REQ-127 SKIPPED 1건, REQ-128·129×3·130 PASSED 추가 |
| 매트릭스 인용 정리 | REQ-112에서 REQ-112 DisplayName이 없는 `RunPlannerTest` 제거, REQ-120 E2E는 REQ-129·130 경유 간접임을 명시, 헤더 출처 rev 3.5 |
| REQ-132 chaosblade-res mem 인자 | 스크립트 경로는 남고 비교 설정에서는 N/S임을 명시 |
| 표기 규약의 "S7 repeat 3" | 반복 값은 각 설정을 따른다로 정정 |
| rev 2.2 mem-percent 문구 | 재현되지 않는 식·"328MB" 제거, decisions.md와 같은 문구 |
| 코드 수정 대응 | REQ-122(최종 검사 사망 시 재기동 뒤 verifyClean 재실행), REQ-146(R1 → R2 정렬), REQ-153(종료 훅이 stress 보조 컨테이너도 정리) 테스트를 매트릭스에 추가 |
| 게이트 재확인(rev 2.4) | 리뷰 반영 뒤 공개 게이트 369/0/0, 루트 게이트 374/0/0(실패/스킵 0), 둘 다 `verifyGateCoverage: OK (49 classes)`. `verify-build-contracts.sh` 통과, `verify-no-leaks.sh --all-labels --tc-image --stress-image` 누수 0 |

## CI 결과 반영(rev 2.5)

| 항목 | 처리 |
|---|---|
| CI run 46677508304에서 pumba-stress CPU_SATURATE·MEM_PRESSURE가 verifyActive INACTIVE | 주입은 성공했고 기본 모드(대상 아래 자식 cgroup)의 부하가 GitHub 러너(cgroup v2, systemd 드라이버)에서 대상 `docker stats`에 합산되지 않은 것이 원인이다. N/S로 선언하지 않고 어댑터에 `--inject-cgroup`(대상 cgroup에 직접 주입)을 붙였다(설계 rev 3.6 §10.7, decisions D-39). 로컬 self-test(REQ-127) 8조합 PASSED |
| REQ-132 | `AdapterScriptTest#resourceAdapterArgs`가 pumba-stress CPU·MEM 두 경로 모두 `--inject-cgroup`을 단언한다(먼저 실패 확인 뒤 스크립트 변경) |
| REQ-139 | petclinic 비교 재실행 run `20261202-004001-bdca`로 증거 교체. pumba-stress R1·R2 판정은 같고(PASS 3회) 수치만 바뀜, verdict 변화는 netem S3 하나(n=1, notes.md) |
| REQ-135·REQ-140 | 🔴 planned 유지. CI 열과 CI 확인은 재실행 라벨 run에서 나온다 |
| 게이트 재확인(rev 2.5) | 공개 게이트 371/0/0, 루트 게이트 376/0/0(실패/스킵 0), 둘 다 `verifyGateCoverage: OK (49 classes)`. `verify-build-contracts.sh` 통과(PASS 21, FAIL 0), `verify-no-leaks.sh --all-labels --tc-image --stress-image` 누수 0 |

## CI 라벨 실행 뒤 갱신(rev 2.6)

| 항목 | 처리 |
|---|---|
| REQ-135·REQ-140 | 🟢. 재실행 라벨 run https://github.com/baekchangjoon/spring-chaos-harness/actions/runs/46692144558(pumba-stress `--inject-cgroup`)에서 serviceSelfTest 18건 PASSED, petclinic 비교 실행 성공, 누수 0. decisions.md Pumba 표 CI 열을 채웠다. Coverage 47/47 |
