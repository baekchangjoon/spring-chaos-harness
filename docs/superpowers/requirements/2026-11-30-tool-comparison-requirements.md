# spring-chaos-harness 2단계(단독 호스트 장애주입 도구 실측 비교) 요구사항명세

> 출처(design spec): [docs/superpowers/specs/2026-11-30-tool-comparison-design.md](../specs/2026-11-30-tool-comparison-design.md) (개정 3, 사용자 지시에 따라 자율 승인 — 결정 기록 D-A)
> 개정 1(2026-11-30): 3벤더 리뷰(Claude Fable 21건, GPT 슬롯 대체 Claude Sonnet 17건, Gemini 4 Argon 부분 응답 4건 + Gemini 3.8 Flash 6건) 반영. 처리 내역은 부록 A.
> 선행 명세: [2026-11-30 1단계 명세](2026-11-30-config-injector-requirements.md)(REQ-017~064). 이 문서는 **REQ-065부터** 정의한다. ID는 재사용하지 않는다.
> 완료 정의(DoD): 커버리지 대상 요구사항(Must + 미연기 Should) 전부가 1개 이상의 통과 수용 테스트를 갖는다. "기존 REQ 개정"의 1단계 REQ도 개정된 수용기준으로 green이어야 한다. 문서의 Drive·Evernote 업로드는 DoD 절차 항목이다(REQ 아님).

## 공통 용어
- **비교 주입기 7종**: `toxiproxy`, `netem`, `pumba`, `chaosblade-net`, `chaosblade-jvm`, `cm4sb`, `docker-pause`. **새 주입기 5종**: 앞에서 `toxiproxy`·`docker-pause`를 뺀 것.
- **비교 설정**: `config/compare-petclinic.yaml`(공개). **로컬 비교 설정**: `config/compare-authuser-local.yaml`.
- **비교 셀 저장소**: `docs/reports/compare-cells.json`. **gap 저장소**: `docs/reports/gap-cells.json`(1단계).
- **PR 게이트**: `.github/workflows/gate.yml`. **비교 job**: `.github/workflows/compare.yml`.
- **서비스 self-test**: `./gradlew serviceSelfTest -Pchaos.config=<설정>`(태그 `ServiceSelfTest`).
- **비교 검사**: `report.cellStore`가 gap 저장소가 아닌 설정에서 `verifyReport`가 추가로 하는 검사(REQ-075).
- 표기 규약은 1단계와 같다. 자동 수용 테스트는 `@DisplayName("REQ-xxx: …")`. 수동·CI 검증은 매트릭스에 증거(run URL·runId·문서 절).
- Docker가 필요한 테스트는 `HarnessSelfTest`(PR 게이트) 또는 `ServiceSelfTest`·`ChaosScenario`(게이트 밖) 태그를 단다. `Unit` 태그 테스트는 Docker·네트워크를 쓰지 않는다.

## 요구사항 목록

### A. 설정 확장

### REQ-065 — command 주입기는 주입 지점·주입 단위·확인 방식을 설정에서 받는다
- 유형: Functional / 우선순위: Must
- 설명: `injectionPoint`(InjectionPoint enum), `unit`(문자열), `verifyMode`(`independent`|`self-reported`)는 command 주입기의 필수 필드다. SPI `FaultInjector`에 `unit()`·`verifyMode()`를 추가하고, `ToxiproxyInjector`는 고정값(`TCP 스트림(프록시)`, `independent`)을 돌려준다.
- 수용기준:
  - Given 세 필드를 가진 command 주입기, When 로드 후 `Injectors.create`, Then `injectionPoint()`가 설정값을 돌려주고, `InjectorMeta`에 unit·verifyMode가 기록되며, 그 주입기의 저널 행 `verifyMode`가 설정값이다.
  - Given 셋 중 하나가 빠진 command 주입기, When 로드, Then `injectors.<name>.<필드>` 경로를 담은 오류가 난다.
  - Given enum에 없는 `injectionPoint` 또는 `verifyMode` 값, Then 허용값을 담은 오류가 난다.
  - Given `toxiproxy` 주입기, Then `unit()`=`TCP 스트림(프록시)`, `verifyMode()`=`independent`이고 저널 행에도 그대로 남는다.
- 검증 레벨: unit

### REQ-066 — `CALL_ERROR` 장애 종류가 있고 command 주입기는 이를 명시해야 한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `CALL_ERROR`를 명시하지 않은 command 주입기, When 로드, Then `injectors.<name>.faults.CALL_ERROR` 경로를 담은 오류가 난다.
  - Given 루트·공개 설정(갱신본), When 로드, Then 성공한다.
  - Given `ToxiproxyInjector`, Then `supported(dep)`에 `CALL_ERROR`가 없고 주입하면 `UnsupportedFaultException`이 난다.
- 검증 레벨: unit

### REQ-067 — `selfTest` 값에 따라 서비스 변수 사용 규칙과 self-test 소속이 정해진다
- 유형: Functional / 우선순위: Must
- 설명: `selfTest`는 `infra`(기본) 또는 `service`. `infra` 주입기는 argv·훅에서 `${chaos.service.container}`·`${chaos.service.port}`를 쓸 수 없다. `HarnessSelfTest`는 `infra` 주입기만, `ServiceInjectorSelfTest`는 `service` 주입기만 열거한다.
- 수용기준:
  - Given `selfTest` 생략 + argv에 `${chaos.service.port}`, When 로드, Then 오류가 난다.
  - Given `selfTest: service` + 같은 argv, When 로드, Then 성공한다. Given `selfTest: other`, Then 허용값 오류.
  - Given infra·service 주입기가 섞인 설정, When `HarnessSelfTest`의 supported·unsupported 케이스 열거, Then service 주입기는 어느 쪽에도 없다. When 서비스 self-test 케이스 열거, Then infra 주입기는 없다.
- 검증 레벨: unit(열거 함수)

### REQ-068 — `service.imageVariant`는 대상의 변형 이미지 이름으로 해석된다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 기본 이미지 `chaos-petclinic:local`과 변형 `cm4sb`, When `VariantImages.resolve`, Then `chaos-petclinic-cm4sb:local`이다(태그·레지스트리 포함 이름도 저장소 부분에만 붙는다).
  - Given 실행 단위의 대상이 그 변형을 선언하지 않은 설정, When 로드, Then `runs[i]`와 주입기 이름을 담은 오류가 난다.
  - Given `selfTestTarget` 대상이 변형을 선언하지 않았거나 그런 대상이 없는 설정, When 로드, Then `injectors.<name>.selfTestTarget` 경로 오류가 난다.
  - Given 서비스 self-test 실행, Then 기동된 서비스 컨테이너의 이미지 ID가 변형 이미지 ID와 같다. And `compareReport`가 만든 그 주입기 셀의 `imageId`가 변형 이미지 ID다.
- 검증 레벨: unit + integration(`ServiceInjectorSelfTest`)

### REQ-069 — `service.env`는 대상 env 뒤에 적용되고 `${chaos.target.profile}`만 치환한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 대상 `profile: mysql`과 `SPRING_PROFILES_ACTIVE: "${chaos.target.profile},chaos-monkey"`, When `ServiceEnv.compute`, Then 값은 `mysql,chaos-monkey`이고 대상 env의 같은 키보다 우선한다.
  - Given `service.env` 값에 `${chaos.dep.port}`, When 로드, Then 허용되지 않은 변수 오류.
- 검증 레벨: unit

### REQ-070 — argv 새 변수와 스크립트 경로 규칙
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 서비스 포트 8080·스택 ID를 가진 입력, When `StackVars.compute(dep)`, Then `service.port`=`8080`, `stack.id`가 들어 있다. 서비스가 없으면 `service.*` 키가 없다.
  - Given argv[0]이 `scripts/injectors/x.sh`, When 실행, Then 하니스 루트 기준 절대경로로 실행된다(JVM 작업 디렉터리와 무관). Given `docker`(슬래시 없음), Then PATH 조회 그대로다.
- 검증 레벨: unit

### REQ-071 — `prepare` 훅은 범위에 맞게 실행되고 실패하면 SPI 셀이 INVALID다
- 유형: Functional / 우선순위: Must
- 설명: `prepare: {scope: stack|dependency, argv}`. `stack` 범위 허용 변수는 `service.*`·`run.id`·`stack.id`, `dependency` 범위는 `vars(dep)` 전부. `StackContext.dependencies()`로 스택이 가진 의존성을 열거한다. 타임아웃은 주입기 `hookTimeoutSeconds`(기본 120).
- 수용기준:
  - Given `scope: stack`, When 스택 기동, Then argv가 1회 실행되고 `source=prepare` 저널 행 1개(소요는 `injectMs`, `kind`·`scenarioId` null)가 남는다.
  - Given `scope: dependency`와 의존성 [DB], Then 1회. [DB, REDIS]면 2회(각 행의 `domain` 기록).
  - Given `scope: stack` 훅 argv에 `${chaos.dep.port}`, When 로드, Then 오류.
  - 생명주기: `CommandInjector.onStackStarted`는 prepare 실패 시 예외를 던지지 않고 실패 사유를 `prepareFailure()`(Optional)로 보관한다. 스택 기동은 계속된다. `ScenarioRunner`는 시나리오마다 `env.injector().prepareFailure()`를 확인한다.
  - Given prepareFailure가 있는 가짜 주입기, When `ScenarioRunner.run`, Then 주입기가 지원하는 SPI 시나리오 셀은 모두 `INVALID(준비 실패: …)`(미지원은 NS 그대로)이고 inject는 불리지 않으며, S0 셀은 정상 측정된다. When 스택 close, Then cleanup·스윕이 실행된다.
  - Given 자손 `sleep`을 남기는 prepare가 `hookTimeoutSeconds`(테스트 2초)를 넘김, Then 준비 실패로 처리되고 자손 프로세스가 5초 안에 사라진다.
- 검증 레벨: unit

### REQ-072 — `cleanup` 훅은 스택 종료 때 실행되고 실패해도 다른 정리를 막지 않는다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `cleanup: {scope: dependency}`와 의존성 [DB, REDIS], When close, Then 2회 실행되고 `source=cleanup` 행 2개가 남는다.
  - Given cleanup이 non-zero, Then 1회 재시도하고, 그래도 실패하면 error가 담긴 행을 남기고 예외 없이 끝난다.
- 검증 레벨: unit

### REQ-073 — 스택 종료 스윕이 보조 컨테이너를 라벨·이미지·네트워크 모드로 한정해 제거한다
- 유형: Non-functional(자원 정리) / 우선순위: Must
- 설명: `HelperSweeper.sweep(stackId, stackContainerIds, tcImage)`. 이미 없는 컨테이너는 무시한다(Testcontainers 정리와 겹쳐도 무해).
- 수용기준:
  - Given `chaos.stack=A` 라벨 alpine 컨테이너와 `chaos.stack=B` 라벨 컨테이너, When `sweep("A", …)`, Then A 것만 제거된다.
  - Given alpine을 `tcImage` 인자로 넘기고, 스택 컨테이너 X의 netns(`--net container:X`)에 붙은 라벨 없는 alpine 컨테이너와 다른 컨테이너 Y의 netns에 붙은 alpine 컨테이너, When `sweep(…, [X], alpine)`, Then X에 붙은 것만 제거된다.
  - Given `test-run=<runId>`·`chaos.helper=true` 라벨 컨테이너, When shutdown hook이 등록하는 정리 함수를 직접 호출, Then 제거된다(SIGKILL 경로는 REQ-099 누수 게이트가 검출).
  - Given 어댑터가 띄우는 보조 컨테이너(Pumba 본체, ChaosBlade 사이드카), When 주입 중 `docker ps --filter label=chaos.stack=<id>`, Then 보이고 `test-run`·`chaos.helper` 라벨도 있다.
- 검증 레벨: integration(`HelperSweepSelfTest`, 태그 HarnessSelfTest, PR 게이트) + integration(`ServiceInjectorSelfTest` 라벨 확인)

### REQ-074 — `runs[].repeat`는 시나리오별 반복 횟수를 정한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `repeat: {S2: 3}`, When 계획, Then 그 단위의 S2 반복 수는 3, 나머지는 1이다.
  - Given 같은 단위로 병합되는 runs 항목의 `{S2: 2}`와 `{S2: 3}`, Then 3이다.
  - Given `{S2: 0}`, `{S2: 6}`, 또는 단위의 시나리오가 아닌 키, When 로드, Then `runs[i].repeat.<키>` 경로 오류.
  - Given gap 저장소 설정(`report` 생략)에 `repeat` 값 >1, When 로드, Then 오류(반복은 비교 저장소에서만).
- 검증 레벨: unit

### REQ-075 — 설정 최상위 `report`가 셀 저장소·렌더링·저널 사본·비교 검사를 정한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `report` 없는 설정, Then 셀 저장소 `docs/reports/gap-cells.json`, gap 리포트·저널 요약 렌더링 켜짐, 저널 사본 꺼짐(1단계 동작).
  - Given `report: {cellStore: docs/reports/compare-cells.json, gapReport: false, keepJournals: true}`, When `RenderReportCli`, Then 임시 디렉터리의 gap 리포트·저널 요약 파일 해시가 바뀌지 않는다. When `RunContext.finish`, Then 셀은 그 저장소에만 병합되고 저널이 `docs/reports/compare-journals/<runId>.jsonl`로 복사된다.
  - Given `gapReport: false` 설정, When `verifyReport`, Then 저널 요약 부재(`docs/injector-journal/<inj>.md`)는 위반이 아니다.
  - Given 비교 셀 저장소 설정, When `verifyReport`, Then 비교 검사를 한다(범위는 **이번 runId의 계획 셀**, 저장소의 다른 실행 셀은 보지 않는다): ① 계획된 모든 셀 키가 이번 runId로 저장소에 있다 ② 그 셀과 attempts에 INVALID가 없다 ③ 반복 n인 SPI 셀(NS 제외)의 attempts 수 = n ④ `keepJournals: true`면 `docs/reports/compare-journals/<runId>.jsonl`이 있다 ⑤ CTK 실행 조건이 충족된 설정이면 `ctk-results.json`의 runId가 이번 실행이고 실험 3개가 있으며 모두 `residual: clean`. 하나라도 어기면 non-zero.
  - And 실행 디렉터리의 meta.json에 `cellStore`가 기록되고, `verifyReport`·`renderReport`는 현재 설정의 `cellStore`와 같은 실행 디렉터리 중 최신 것만 고른다(비교 실행 뒤 루트 `renderReport`가 비교 실행을 집어 오지 않게).
- 검증 레벨: unit(`RenderReportCliTest`, `RunContextTest`, `ReportVerifierTest`, `RunMetaIoTest`) + E2E(REQ-094)

### B. 시나리오

### REQ-076 — S7은 CALL_ERROR로 주입하고 S1과 같은 기준으로 판정한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given S7과 CALL_ERROR 지원 주입기, When 실행, Then 15초 프로브로 판정한다. 유한 시간 응답이면 PASS, 상태 503이면 idealMet.
  - Given CALL_ERROR 미지원 주입기, Then `NS` 셀.
  - And S7 셀은 `verifyReport`의 HTTP 증거 형식 검사를 받는다.
- 검증 레벨: unit

### REQ-077 — S0은 주입 없이 판정 요청 1회의 상태·시간을 기록한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given S0이 있는 실행 단위, When 실행, Then inject를 부르지 않고, 15초 프로브 1회, 셀의 injector·wiring은 단위의 값, 증거에 상태와 응답 시간, 저널 행 0개. 응답이 있으면 PASS, 상태 <500이면 idealMet, 응답이 없으면 RED.
  - And S0 셀은 HTTP 증거 형식 검사를 받는다.
- 검증 레벨: unit

### REQ-078 — S0·S7은 기본 시나리오에 없다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `scenarios`를 생략한 DB 실행 단위, When 계획, Then S0·S7이 없다.
  - Given 루트 설정(갱신본), When 계획, Then 1단계와 같은 81셀(REQ-022 유지).
- 검증 레벨: unit

### C. 반복 측정

### REQ-079 — 반복 셀의 verdict는 "어느 시도든 RED면 RED, 아니면 최빈값"으로 집계된다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given [PASS, PASS, RED], Then RED. Given [PASS, INVALID, PASS], Then PASS. Given [PASS, INVALID], Then INVALID(동률 순서 INVALID → NS → NA → PASS, 설계 6.6과 같음).
  - And 셀의 minMet·idealMet·evidence는 집계 verdict와 같은 첫 시도에서, timestamp는 마지막 시도에서 온다.
  - Given 2번째 시도에서 원복 실패(abort), Then 3번째 시도는 돌지 않고 셀 attempts는 2개이며 단위의 남은 시나리오는 1단계 abort 규칙(`INVALID(선행 원복 실패)`)을 따른다.
  - Given gap 저장소 설정, Then 셀 JSON에 `attempts`·`flaky`가 없다(기존 셀 직렬화 불변). Given 비교 저장소 설정, Then 반복 1 셀도 attempts 1개를 갖는다(매트릭스 값의 출처).
- 검증 레벨: unit

### REQ-080 — 흔들림(flaky)과 경계(boundary)를 표시한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - flaky: [PASS, INVALID, PASS] → true. HTTP 상태 문자열 [500, TIMEOUT, 500](모두 RED) → true. S4 responded [15, 12, 15] → true. S5 recovered [true, false] → true. 모두 같으면 false.
  - boundary(`elapsed ≥ 프로브 타임아웃 × 0.9`): S2 36000ms → true, 35999ms → false. S4 maxMs 27000 → true. 15초 프로브 13500ms → true, 13499ms → false. 무응답(TIMEOUT) 시도 → false(boundary는 응답한 시도에만).
- 검증 레벨: unit

### REQ-081 — 저널 행은 셀 키와 시도 번호로 셀과 대응한다
- 유형: Functional / 우선순위: Must
- 설명: `JournalEntry`에 `domain`·`wiring`·`attempt`·`verifyMode`를 추가한다. 기존 행(필드 없음)은 null로 읽는다.
- 수용기준:
  - Given repeat 3 셀, When 실행, Then `source=report` 행 3개, `attempt` 1·2·3.
  - Given NS 셀 또는 abort로 채운 INVALID 셀, Then 행 0개.
  - Given 같은 injector·target·scenarioId이지만 도메인(DB/REDIS)이나 배선이 다른 두 셀, When `verifyReport`, Then 각 셀은 자기 행만 매칭되어 거짓 위반이 없다.
  - Given 시도 수보다 행이 적거나 어느 행의 `verifyClean`이 ACTIVE, Then 위반.
  - And `JournalSummary`는 `source=report` 행만 집계한다.
- 검증 레벨: unit

### D. 변형 이미지·도구 고정

### REQ-082 — `buildImages`가 변형 이미지를 만들고 출처 라벨을 다시 단다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given petclinic `variants`, When 변형 빌드 명령 구성, Then `--build-arg BASE_IMAGE=<기본 이미지>`와 기본 이미지의 `org.opencontainers.image.revision`·`chaos.dirty`·`chaos.ref` 값을 담은 `--label`, `chaos.variant`·`chaos.base.id`·`chaos.dockerfile.sha` `--label`이 있다.
  - Given 실제 `buildImages`(비교 설정), Then `chaos-petclinic-cm4sb:local`·`chaos-petclinic-cbjvm:local`의 `docker inspect` 라벨이 위와 같다.
- 검증 레벨: unit(`ImageBuilderTest`) + integration(로컬·비교 job 증거)

### REQ-083 — 기본 이미지가 바뀌면 변형 이미지는 stale이다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 변형의 `chaos.base.id` ≠ 현재 기본 이미지 ID, When 노후 검사, Then 사유 "기본 이미지 바뀜"으로 stale이고 strict에서 실패한다.
  - Given 변형 이미지 없음 또는 변형 Dockerfile sha 불일치, Then 기존 사유로 stale이다.
  - 실행 지점: `ServicePreconditionTest`는 대상의 기본 이미지와 선언된 모든 변형을 검사한다. `serviceSelfTest`·`chaosReport`(`compareReport` 포함)는 `-Pchaos.strictImages=true`면 스택이 실제로 쓰는 서비스 이미지(기본 또는 변형)를 `ChaosStack.start()` 전에 `ImageFreshness.enforce`로 검사한다. 비교 job은 세 태스크 모두에 strict를 넘긴다.
  - Given stale 변형 + strict, When `serviceSelfTest`, Then 스택을 띄우지 않고 실패한다.
- 검증 레벨: integration(`ImageFreshnessTest`, HarnessSelfTest) + unit(`StrictImageGateTest` — strict 속성 전달과 호출 지점)

### REQ-084 — 도구 버전·체크섬은 `scripts/tools.lock` 한 곳과 일치한다
- 유형: Non-functional / 우선순위: Must
- 수용기준: Given 변형 Dockerfile·어댑터 스크립트·`fetch-tools.sh`에 적힌 이미지 다이제스트·tarball sha256·jar sha256, When `ToolsLockTest`, Then 모두 tools.lock 값과 같다. 하나라도 다르면 실패.
- 검증 레벨: unit

### REQ-085 — `fetchTools`가 체크섬을 확인하고 Docker 서버 아키텍처로 고른다
- 유형: Functional / 우선순위: Must
- 설명: `fetch-tools.sh`는 `TOOLS_LOCK`(lock 파일 경로)·`TOOLS_BASE_URL`(tarball 기준 URL, `file://` 허용)·`TOOLS_DIR`(출력 디렉터리, 기본 `build/tools`)·`TOOLS_SKIP_PULL=1`(이미지 받기 생략, 오프라인 계약 단계용) 재정의를 받는다. 계약 단계는 `build/contract/tools`만 쓰고 실제 `build/tools`는 건드리지 않는다.
- 수용기준:
  - Given 가짜 tarball과 그 sha256을 적은 임시 lock, `TOOLS_BASE_URL=file://…`, When 실행, Then `build/tools/chaosblade-1.8.2-linux_<arch>/`가 생긴다(`<arch>`는 `docker version -f {{.Server.Arch}}`).
  - Given lock의 sha256과 다른 가짜 tarball, Then non-zero로 끝나고 `build/tools/` 아래에 풀린 디렉터리·임시 파일을 남기지 않는다.
  - Given 비교 job, Then 실제 다운로드로 `fetchTools`가 성공한다(로그 증거).
- 검증 레벨: integration(`scripts/verify-build-contracts.sh`의 오프라인 단계, PR 게이트) + E2E(비교 job)

### E. 새 주입기와 자체 검증

### REQ-086 — 서비스 self-test는 `selfTest: service` 주입기의 지원 장애를 실제 서비스 스택에서 확인한다
- 유형: Functional / 우선순위: Must
- 설명: 태그 `ServiceSelfTest`, 기본 `test`에서 제외, `serviceSelfTest` 태스크로만 실행(`allowZeroInvocations`). 대상은 주입기별 `selfTestTarget`(기본 첫 `visibility: public` 대상. 비공개 대상도 명시 지정 가능), 대상이 가진 의존성을 모두 띄우고 주입은 DB에만, 배선은 설계 6.1 표.
- 수용기준(종류별 판정 — 응답 시간은 baseline 대비):

  | FaultKind | 프로브 타임아웃 | 증상 판정 |
  |---|---|---|
  | LATENCY(1500ms) | 40초 | 응답 경과 ≥ baseline + 1000ms, 또는 프로브 타임아웃 |
  | DOWN_REFUSE, DOWN_BLACKHOLE, RESET | 15초 | 2xx가 아님(5xx·연결 오류·클라이언트 타임아웃) |
  | CALL_ERROR | 15초 | 5xx |

  - Given 지원 종류 K, When inject, Then `verifyActive`=ACTIVE(UNVERIFIED 불허)이고 위 증상 판정을 만족한다.
  - When 원복, Then `verifyClean`=INACTIVE, `self-reported` 주입기는 status 출력이 문자 그대로 `clean`, 30초 안에 baseline 상태로 복귀.
  - 시간 상한(종류당): 주입 대기 20초 + 증상 40초 + 원복 30초 + 복귀 30초 + 여유 30초 = 150초.
  - Given 미지원 종류, Then `UnsupportedFaultException`.
  - Given 기본 `./gradlew test`, Then 게이트 JUnit XML에 `ServiceInjectorSelfTest` testcase가 0건이다.
- 검증 레벨: integration(`ServiceInjectorSelfTest`) + 빌드 계약(`verify-build-contracts.sh`의 태그 제외 단계)

### REQ-087 — `netem` 주입기가 서비스 self-test를 통과한다
- 유형: Functional / 우선순위: Must
- 수용기준: Given 비교 설정, Then `netem`의 DOWN_REFUSE·DOWN_BLACKHOLE·LATENCY·RESET이 REQ-086 기준을 통과한다. DOWN_REFUSE와 RESET은 같은 iptables 규칙이므로 status는 같은 규칙의 존재로 확인한다.
- 검증 레벨: integration(`ServiceInjectorSelfTest[netem]`)

### REQ-088 — `pumba` 주입기가 서비스 self-test를 통과한다
- 유형: Functional / 우선순위: Must
- 수용기준: Given 비교 설정, Then `pumba`의 DOWN_BLACKHOLE·LATENCY가 REQ-086 기준을 통과하고, 주입 중 qdisc 출력에 지터 항목이 없다.
- 검증 레벨: integration(`ServiceInjectorSelfTest[pumba]`)

### REQ-089 — `chaosblade-net` 주입기가 서비스 self-test를 통과한다
- 유형: Functional / 우선순위: Must
- 수용기준: Given 비교 설정, Then DOWN_BLACKHOLE·LATENCY가 REQ-086 기준을 통과하고, 사이드카는 prepare(dependency)에서 생성되며 스택 종료 후 남지 않는다.
- 검증 레벨: integration(`ServiceInjectorSelfTest[chaosblade-net]`)

### REQ-090 — `chaosblade-jvm` 주입기가 서비스 self-test를 통과한다
- 유형: Functional / 우선순위: Must
- 수용기준: Given 비교 설정(`-cbjvm` 변형), Then LATENCY·CALL_ERROR가 REQ-086 기준을 통과하고, 그 스택의 `source=prepare` 저널 행은 1개다(attach 1회).
- 검증 레벨: integration(`ServiceInjectorSelfTest[chaosblade-jvm]`)

### REQ-091 — `cm4sb` 주입기가 서비스 self-test를 통과하고 status가 assault 내용을 비교한다
- 유형: Functional / 우선순위: Must
- 설명: `cm4sb.sh status`는 3상태를 출력한다: `active`(enabled이고 assault가 요청 종류·값과 같음), `clean`(disabled), `mismatch`(그 밖). 단위 테스트용으로 `CM4SB_BASE_URL` 재정의 시 호스트 curl로 직접 호출한다.
- 수용기준:
  - Given 비교 설정(`-cm4sb` 변형), Then LATENCY·CALL_ERROR가 REQ-086 기준을 통과한다.
  - Given WireMock이 enabled=true·exceptionsActive만 켜진 assault를 돌려줌, When `status … latency 3000`, Then `mismatch`. enabled=false면 `clean`. 요청과 같으면 `active`.
- 검증 레벨: integration(`ServiceInjectorSelfTest[cm4sb]`) + unit(`AdapterScriptTest#cm4sbStatusThreeStates`)

### REQ-092 — 비동기 도구의 inject는 독립 확인으로 장애를 관측한 뒤 반환한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `pumba` LATENCY inject, When 반환 직후 verify, Then `active`(REQ-088 경로).
  - Given PATH 앞에 둔 가짜 `docker`(qdisc를 끝내 보여주지 않음), When `pumba.sh latency …`(대기 상한 재정의 2초), Then non-zero로 끝나고 소요가 상한 + 3초 안이다.
- 검증 레벨: integration + unit(`AdapterScriptTest#pumbaInjectFailsWhenNeverObserved`)

### F. 비교 실행·매트릭스

### REQ-093 — 비교 설정의 계획은 56셀이고 예상 NS는 설계 6.1 표의 24키다
- 유형: Functional / 우선순위: Must
- 수용기준: Given `config/compare-petclinic.yaml`, When `RunPlanner.cells`, Then 56개(S0은 SPI 밖이지만 단위 주입기별 셀, REQ-022 개정)이고, 각 주입기 설정의 지원 종류로 NS가 될 키 집합이 설계 6.1 "예상 NS" 표와 정확히 같다.
- 검증 레벨: unit(PR 게이트)

### REQ-094 — `compareReport`가 비교 셀을 만들고 1단계 산출물을 건드리지 않는다
- 유형: Functional / 우선순위: Must
- 설명: `compareReport` = `fetchTools` → `chaosReport` → `verifyReport` → `renderComparison`. `-Pchaos.config` 미지정이면 실패한다.
- 수용기준:
  - Given 비교 설정, When `./gradlew compareReport -Pchaos.config=config/compare-petclinic.yaml`, Then exit 0(비교 검사 REQ-075 ④까지 통과 — INVALID 0, attempts 수, CTK 결과를 `verifyReport`가 강제).
  - And 실행 전후 `gap-cells.json`·`docs/resilience-gap-report.md`·`docs/injector-journal/*`의 해시가 같다.
  - Given `-Pchaos.config` 없이 `compareReport`, Then 오류로 실패한다.
- 검증 레벨: E2E(로컬 runId + 비교 job run) + 빌드 계약(설정 누락 실패)

### REQ-095 — `renderComparison`이 표 1~4를 결정적으로 만든다
- 유형: Functional / 우선순위: Must
- 설명: 입력은 비교 셀 저장소의 **모든** 셀(대상이 렌더링 설정에 없어도 싣는다, D-21), 주입기 정의는 `config/compare-*.yaml` 전부의 합집합, 값의 status·elapsed는 셀 attempts에서 읽는다.
- 수용기준:
  - Given 픽스처 셀·저널·설정·ctk-results, When 렌더링 두 번, Then 같은 바이트이고 표 1(주입기 개요), 표 2(실측 매트릭스, 열=(주입기, 배선)), 표 3(준비·주입·원복 소요 최소/중앙값/최대 + 어댑터 오버헤드 주석), 표 4(CTK 대조 + 고정 해석 문구)가 있다.
  - And 표 2에 흔들림(`⚠`), 경계(`⏱`), 자기 보고(`ⓢ`), 같은 규칙(`†`, netem S1·S3) 기호가 픽스처대로 나오고, 표 머리에 기호 범례가 있다.
  - And 커밋된 `docs/tool-comparison/matrix.md`는 커밋된 입력으로 렌더링한 결과와 바이트 동일하다.
- 검증 레벨: unit(`ComparisonRendererTest`, `DocDriftTest#matrixMatchesRender`)

### REQ-096 — 저널 사본이 없거나 남는 경우를 처리한다
- 유형: Functional / 우선순위: Should
- 수용기준:
  - Given 사본이 없는 runId의 셀, When 렌더링, Then 표 3에서 빠지고 표 아래 누락 runId 목록에 나온다.
  - Given 비교 셀 저장소가 참조하지 않는 사본 파일, Then 렌더링 후 지워진다.
- 검증 레벨: unit

### G. Chaos Toolkit

### REQ-097 — Chaos Toolkit 실험 3개가 실행·기록되고 잔존 장애가 없다
- 유형: Functional / 우선순위: Must
- 설명: 실험은 HTTP 프로바이더만 쓰고 CTK 컨테이너에는 docker.sock을 마운트하지 않는다. `chaos run --rollback-strategy always`. 가설 타임아웃은 s2 40초, s7·s1 15초. CTK 결과는 셀 저장소에 넣지 않는다.
- 수용기준:
  - Given 비교 설정, When `CtkExperimentScenarioTest`, Then `ctk-results.json`에 `runId`와 실험 3개(`s2-cm4sb-latency`, `s7-cm4sb-error`, `s1-toxiproxy-down`)의 status(completed|deviated|failed)·소요·롤백 실행 여부·`residual`(clean|active)이 남는다.
  - And `residual`은 실험 후 `cm4sb.sh status`와 DB 프록시 enabled 조회로 정한다. clean이 아니면 `verifyReport` 비교 검사가 실패한다(REQ-075 ④).
  - And CTK 컨테이너 설정(`CtkContainers.create`)에 docker.sock 바인드가 없고 `test-run` 라벨이 있다(단위 확인). 실험 후 CTK 컨테이너가 남지 않는다.
  - And 실행 후 비교 셀 저장소의 셀 수는 CTK 실행 전과 같다.
- 검증 레벨: E2E(compareReport) + unit(`CtkContainersTest`)

### REQ-098 — CTK 실행 조건이 맞지 않으면 skip 사유를 기록한다
- 유형: Functional / 우선순위: Should
- 수용기준: Given `cm4sb` 주입기나 petclinic `cm4sb` 변형이 없는 설정(예: 공개 설정), When 조건 판단, Then 실행하지 않고 `build/chaos/<runId>/ctk/skipped.txt`에 사유를 쓰며 `ctk-results.json`·meta.json은 바뀌지 않는다.
- 검증 레벨: unit(`CtkConditionsTest`)

### H. 자원 정리·CI·회귀·게이트

### REQ-099 — 비교 실행 후 누수가 0이다
- 유형: Non-functional / 우선순위: Must
- 수용기준:
  - CI: Given 비교 job의 `serviceSelfTest` 직후와 `compareReport` 직후 각각, When `scripts/verify-no-leaks.sh --all-labels --tc-image`, Then 라벨 컨테이너·네트워크 0개이고 새 `--tc-image` 검사(tools.lock의 Pumba tc 이미지 ancestor 컨테이너 0개)도 통과한다.
  - 로컬: Given 각 Gradle 호출 직후, When `scripts/verify-no-leaks.sh`(run-ids 범위), Then 0개. 로컬에서는 `--all-labels`·`--tc-image`를 쓰지 않는다(공유 호스트의 다른 세션 오탐 방지).
  - And `verify-no-leaks.sh --tc-image`의 양성·음성 대조가 빌드 계약에 있다.
- 검증 레벨: E2E(CI·로컬 증거) + 빌드 계약

### REQ-100 — PR 게이트는 비교 설정을 검증하고 비교 job은 수동·주기·라벨로 실행된다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given gate.yml, Then `validateChaosConfig -Pchaos.config=config/compare-petclinic.yaml` 단계가 있다.
  - Given compare.yml, Then 트리거가 `workflow_dispatch`, 주 1회 `schedule`, `pull_request`의 `labeled`(라벨 `run-compare`일 때만 job 실행)이고, 순서가 `fetchTools buildImages(strict)` → `serviceSelfTest` → 누수 게이트 → `compareReport` → 누수 게이트이며, 산출물을 아티팩트로 올리고, `timeout-minutes`와 `concurrency` 그룹이 있다(`WorkflowContractTest`, YAML 파싱).
  - Given 이 PR에 `run-compare` 라벨, Then compare job run 1회가 green이다(병합 전 증거). 병합 후 `workflow_dispatch` 1회는 후속 확인으로 기록한다.
- 검증 레벨: unit(`WorkflowContractTest`) + E2E(CI run 증거)

### REQ-101 — 1단계 게이트와 리포트가 회귀하지 않는다
- 유형: Non-functional / 우선순위: Must
- 수용기준:
  - Given 공개 설정, When `./gradlew buildImages test` + 빌드 계약 + 누수 게이트, Then green.
  - Given 루트 설정, When 게이트, Then green. When `chaosReport verifyReport`, Then exit 0, 81셀, INVALID 0. 직전 실행(runId `20261130-161828-885e`: pass 60 / red 14 / N/S 4 / N/A 3) 대비 verdict가 바뀐 셀은 `docs/reports/notes.md`에 원인과 함께 기록된다.
- 검증 레벨: E2E(로컬·CI)

### REQ-104 — 새 게이트 테스트 클래스가 게이트 커버리지 목록에 등록된다
- 유형: Non-functional / 우선순위: Must
- 수용기준: Given build.gradle `gateExpectedClasses`, Then 이 명세의 `Unit`·`HarnessSelfTest` 테스트 클래스(정규화 이름) — `com.chaos.report.AttemptAggregationTest`, `com.chaos.report.ComparisonRendererTest`, `com.chaos.report.RenderReportCliTest`, `com.chaos.report.RunContextTest`, `com.chaos.support.StackVarsTest`, `com.chaos.support.VariantImagesTest`, `com.chaos.support.ServiceEnvTest`, `com.chaos.support.HelperSweepSelfTest`, `com.chaos.tools.ToolsLockTest`, `com.chaos.tools.AdapterScriptTest`, `com.chaos.ctk.CtkConditionsTest`, `com.chaos.ctk.CtkContainersTest`, `com.chaos.gate.WorkflowContractTest`, `com.chaos.injector.ToxiproxyInjectorTest`, `com.chaos.selftest.SelfTestEnumerationTest`, `com.chaos.report.RunMetaIoTest`, `com.chaos.image.StrictImageGateTest` — 가 모두 있고, `verifyGateCoverage`가 0건 실행을 실패로 본다.
- 검증 레벨: 빌드 계약(`verifyGateCoverage` 통과)

### I. 문서

### REQ-102 — 비교 문서가 있고 usage-notes가 도구별 필수 항목을 갖는다
- 유형: Functional(산출물) / 우선순위: Must
- 수용기준: Given `docs/tool-comparison/`, Then `README.md`, `matrix.md`(생성물), `usage-notes.md`, `selection-guide.md`, `decisions.md`가 있고, usage-notes는 비교 주입기 7종과 Chaos Toolkit마다 필수 항목(설치·권한, 아키텍처, 원복 방식·책임 주체, 조용한 실패, BLACKHOLE 실패 단계, 지연 중 커넥션 점유, 실측 지표)을 절로 갖는다.
- 검증 레벨: unit(`DocDriftTest#usageNotesHaveRequiredSections`)

### REQ-105 — 선택 가이드는 근거를 인용하고 n=1 셀로 우열을 판단하지 않는다
- 유형: Functional(산출물) / 우선순위: Must
- 수용기준: Given selection-guide, Then 추천마다 근거 셀 키(`injector|wiring|domain|service|scenarioId`) 또는 spike 절을 인용하고, 응답 시간은 최소/최대로 쓰며, n=1 셀만으로 우열을 판단하지 않고, 데이터로 뒷받침되지 않는 평가는 "추측"으로 표시한다.
- 검증 레벨: 수동 검토(체크리스트 증거) + unit(`DocDriftTest#selectionGuideCitesExistingCells` — 인용한 셀 키가 비교 저장소에 실재)

### REQ-106 — 레포 README가 비교 실행 절차와 설정 변경을 안내한다
- 유형: Functional(산출물) / 우선순위: Must
- 수용기준: Given README, Then 비교 실행 절차(`fetchTools`, `serviceSelfTest`, `compareReport`, `renderComparison`)와 command 주입기 필수 필드 변경(`injectionPoint`, `unit`, `verifyMode`, `CALL_ERROR`)이 있고, 참조한 태스크·테스트가 실재한다.
- 검증 레벨: unit(`DocDriftTest`, scope에 README·`docs/tool-comparison/README.md` 포함)

### REQ-103 — 로컬 비교 설정(auth-user 교차 실행)이 동작한다
- 유형: Functional / 우선순위: Could
- 설명: auth-user는 비공개 대상이라 `selfTestTarget: auth-user`를 명시하고, self-test 스택은 auth-user의 의존성(MySQL, Redis)을 모두 띄운다.
- 수용기준: Given `config/compare-authuser-local.yaml`과 tainted 소스, When `compareReport`, Then exit 0이고 셀이 비교 셀 저장소에 추가된다.
- 검증 레벨: E2E(로컬)

## 기존 REQ 개정(1단계 명세)

| REQ | 개정 내용 | 수용 테스트 |
|---|---|---|
| REQ-020 | argv 허용 변수에 `service.port`, `stack.id` 추가. `service.env` 전용 컨텍스트(`target.profile`) 추가. "서비스 변수 금지"는 `selfTest: infra` 주입기에만 적용하고 `service.port`도 검사 | `HarnessConfigTest#substitutionRules`(갱신) |
| REQ-022 | "SPI 밖 셀은 주입기 축과 곱하지 않는다"의 예외로 S0(단위 주입기별 셀). 루트 81셀 불변 | `RunPlannerTest#rootConfigReproducesBaselineScope`, `#compareConfigPlans56CellsWithExpectedNs` |
| REQ-024 | `HarnessSelfTest`는 `selfTest: infra` 주입기만 열거. `spec()`에 CALL_ERROR 분기 추가, supported 케이스에서는 제외되고 unsupported 케이스에 포함(Toxiproxy·docker-pause 미지원) | `HarnessSelfTest`, `SelfTestEnumerationTest` |
| REQ-025/026 | `docker-pause`의 `supported(DB)`는 {DOWN_BLACKHOLE} 유지, `CALL_ERROR: unsupported` 명시 | 기존 테스트 |
| REQ-036/059 | 저널 매칭 키를 셀 키 전체 + attempt로(REQ-081). 검사 대상 저장소는 `report.cellStore`, 비교 저장소면 비교 검사 추가(REQ-075) | `ReportVerifierTest`(갱신) |
| REQ-042 | 저널 행 스키마에 domain·wiring·attempt·verifyMode, source 값에 prepare·cleanup. 요약은 source=report만. `gapReport: false`면 요약 존재 검사 생략 | `JournalTest`, `ReportVerifierTest` |
| REQ-048 | `gateExpectedClasses`에 REQ-104 목록 추가 | `verifyGateCoverage` |
| REQ-055 | `DocDriftTest` scope에 `docs/tool-comparison/README.md`와 이 명세의 매트릭스 추가(구현 완료 시점) | `DocDriftTest` |
| REQ-063 | 허용 scenarioId에 S0·S7 추가 | `ReportVerifierTest`, `GapReportTest` |

1단계 명세의 해당 REQ에 "2단계 개정(이 문서) 참조" 한 줄을 추가한다.

## 추적 매트릭스

| REQ-ID | 요구사항 | 수용 테스트 | Level | Status |
|--------|----------|-------------|-------|--------|
| REQ-065 | 주입 지점·단위·확인 방식 필수 | `HarnessConfigTest#commandInjectorRequiresPointUnitVerifyMode`, `CommandInjectorTest#injectionPointAndVerifyModeFromConfig`, `ToxiproxyInjectorTest#unitAndVerifyMode`, `RunContextTest#injectorMetaRecordsUnitAndVerifyMode` | unit | 🟢 green |
| REQ-066 | CALL_ERROR 명시 의무 | `HarnessConfigTest#callErrorMustBeDeclared`, `ToxiproxyInjectorTest#callErrorUnsupported` | unit | 🟢 green |
| REQ-067 | selfTest 규칙·열거 | `HarnessConfigTest#serviceVarsOnlyForServiceSelfTest`, `SelfTestEnumerationTest#infraAndServiceSplit` | unit | 🟢 green |
| REQ-068 | 변형 이미지 해석·검증 | `VariantImagesTest#resolve`, `HarnessConfigTest#imageVariantMustExist`, `HarnessConfigTest#selfTestTargetMustExist`, `ServiceInjectorSelfTest`(이미지 ID) | unit+integration | 🟢 green |
| REQ-069 | service.env | `ServiceEnvTest#overridesTargetEnvAndSubstitutesProfile`, `HarnessConfigTest#serviceEnvRejectsArgvVars` | unit | 🟢 green |
| REQ-070 | 새 변수·스크립트 경로 | `StackVarsTest#servicePortAndStackId`, `CommandInjectorTest#relativeScriptResolvedAgainstRootWithSpaces` | unit | 🟢 green |
| REQ-071 | prepare 훅 | `CommandInjectorTest#prepareFailureRecordedNotThrown`, `CommandInjectorTest#prepareScopes`, `HarnessConfigTest#hookScopeVars`, `ScenarioRunnerTest#prepareFailureInvalidatesSpiCells`, `CommandInjectorTest#prepareTimeoutKillsDescendants` | unit | 🟢 green |
| REQ-072 | cleanup 훅 | `CommandInjectorTest#cleanupPerDependencyRetriesNeverThrows` | unit | 🟢 green |
| REQ-073 | 종료 스윕 | `HelperSweepSelfTest#byStackLabel`, `#tcImageByNetworkMode`, `#shutdownCleanup`, `HelperSweeperTest#conflictInProgressContinuesSweep`, `ServiceInjectorSelfTest`(보조 컨테이너 라벨, 사이드카·Pumba 는 1개 이상), `SelfTestEnumerationTest#helperLabelCheckNotVacuous` | integration | 🟢 green |
| REQ-074 | repeat 설정 | `RunPlannerTest#repeatPerScenarioMergedByMax`, `HarnessConfigTest#repeatValidation`, `HarnessConfigTest#repeatRequiresCompareStore` | unit | 🟢 green |
| REQ-075 | report 설정·비교 검사 | `RunContextTest#reportConfigSelectsStoreAndCopiesJournal`, `RenderReportCliTest#gapReportFalseWritesNothing`, `ReportVerifierTest#journalSummaryNotRequiredWhenGapReportOff`, `ReportVerifierTest#compareChecksScopedToRun`, `RunMetaIoTest#latestRunDirMatchesCellStore` | unit | 🟢 green |
| REQ-076 | S7 | `ScenarioJudgeTest#s7`, `ScenarioRunnerTest#s7CallError`, `ReportVerifierTest#httpEvidenceIncludesS0S7` | unit | 🟢 green |
| REQ-077 | S0 | `ScenarioRunnerTest#s0NoInjection` | unit | 🟢 green |
| REQ-078 | S0·S7 기본 제외 | `RunPlannerTest#defaultsExcludeS0S7`, `RunPlannerTest#rootConfigReproducesBaselineScope` | unit | 🟢 green |
| REQ-079 | 반복 집계 | `AttemptAggregationTest#redWins`, `#majority`, `#tieOrder`, `#representativeAttempt`, `CellStoreTest#gapStoreJsonUnchanged`, `ScenarioRunnerTest#abortStopsRemainingAttempts`, `#inactiveVerifyCleanExceptionKeepsOneAttempt` | unit | 🟢 green |
| REQ-080 | flaky·boundary | `AttemptAggregationTest#flaky`, `#boundaryThresholds` | unit | 🟢 green |
| REQ-081 | 저널 키·불변식 | `ScenarioRunnerTest#repeatWritesOneRowPerAttempt`, `ReportVerifierTest#journalMatchesFullCellKeyAndAttempts`, `JournalTest#summaryCountsReportRowsOnly` | unit | 🟢 green |
| REQ-082 | 변형 빌드·라벨 | `ImageBuilderTest#variantBuildRelabels`, 로컬 `docker inspect` 증거 — 로컬 `buildImages` 후 `docker inspect`: `chaos-petclinic-cm4sb/cbjvm:local` 에 `chaos.base.id`·revision 라벨(ledger Task 9) | unit+integration | 🟢 green |
| REQ-083 | 변형 stale·검사 지점 | `ImageFreshnessTest#variantStaleWhenBaseChanged`, `#variantStaleWhenVariantDockerfileChanged`, `StrictImageGateTest#strictPropagatedAndEnforcedBeforeStart` | integration+unit | 🟢 green |
| REQ-084 | tools.lock 정합 | `ToolsLockTest#allPinsMatchLock` | unit | 🟢 green |
| REQ-085 | fetchTools | `verify-build-contracts.sh`(fetch-tools 오프라인 단계), 비교 job 로그 — 로컬 실제 다운로드(arm64) + 계약 오프라인 단계 PASS | integration+E2E | 🟢 green |
| REQ-086 | 서비스 self-test 계약 | `ServiceInjectorSelfTest`, `verify-build-contracts.sh`(태그 제외 단계) — `serviceSelfTest`(비교 설정, strict) 5종 PASSED | integration | 🟢 green |
| REQ-087 | netem | `ServiceInjectorSelfTest[netem]` | integration | 🟢 green |
| REQ-088 | pumba | `ServiceInjectorSelfTest[pumba]` | integration | 🟢 green |
| REQ-089 | chaosblade-net | `ServiceInjectorSelfTest[chaosblade-net]` | integration | 🟢 green |
| REQ-090 | chaosblade-jvm | `ServiceInjectorSelfTest[chaosblade-jvm]` | integration | 🟢 green |
| REQ-091 | cm4sb | `ServiceInjectorSelfTest[cm4sb]`, `AdapterScriptTest#cm4sbStatusThreeStates` | integration+unit | 🟢 green |
| REQ-092 | 비동기 inject 대기 | `ServiceInjectorSelfTest[pumba]`, `AdapterScriptTest#pumbaInjectFailsWhenNeverObserved` | integration+unit | 🟢 green |
| REQ-093 | 비교 계획 56셀·NS 24 | `RunPlannerTest#compareConfigPlans56CellsWithExpectedNs` | unit | 🟢 green |
| REQ-094 | compareReport E2E | 로컬 `compareReport` runId, 비교 job run, `verify-build-contracts.sh`(설정 누락 실패) — run `20261201-085553-4f95`: verifyReport OK, 56셀, INVALID 0, gap 산출물 해시 불변 | E2E | 🟢 green |
| REQ-095 | renderComparison | `ComparisonRendererTest#deterministicFourTables`, `#markers`, `DocDriftTest#matrixMatchesRender` | unit | 🟢 green |
| REQ-096 | 저널 사본 처리 | `ComparisonRendererTest#missingAndOrphanJournals` | unit | 🟢 green |
| REQ-097 | CTK 실험 | `CtkExperimentScenarioTest`(compareReport), `CtkContainersTest#noDockerSockAndLabeled` — run `20261201-085553-4f95`: s2 completed / s7 deviated / s1 failed, 잔존 clean | E2E+unit | 🟢 green |
| REQ-098 | CTK skip 기록 | `CtkConditionsTest#skipWritesReasonOnly` | unit | 🟢 green |
| REQ-099 | 누수 0 | `verify-no-leaks.sh --all-labels --tc-image`(CI), run-ids 범위(로컬), 빌드 계약(tc-image 대조) — 로컬 각 호출 뒤 `verify-no-leaks.sh` 0, 계약 `--tc-image` 양성·음성 PASS | E2E | 🟢 green |
| REQ-100 | PR 게이트·비교 job | `WorkflowContractTest#compareWorkflowShape`, `#gateValidatesCompareConfig`, PR 라벨 run — PR #3 라벨 run https://github.com/baekchangjoon/spring-chaos-harness/actions/runs/46551637596 green(amd64: 서비스 self-test 5/5, verifyReport OK run `20261201-012030-6dd0`, 누수 0 ×2) | unit+E2E | 🟢 green |
| REQ-101 | 1단계 회귀 | 공개·루트 게이트, 루트 `chaosReport verifyReport` runId — 공개·루트 게이트 green, 루트 run `20261201-093538-d07c` verifyReport OK 81셀 INVALID 0, 변화 1셀 notes.md 기록 | E2E | 🟢 green |
| REQ-102 | 비교 문서·usage-notes 항목 | `DocDriftTest#usageNotesHaveRequiredSections` | unit | 🟢 green |
| REQ-103 | 로컬 auth-user 비교 | 로컬 `compareReport` — 3단계 REQ-142 run `20261201-231415-b18b` verifyReport OK, 40셀, INVALID 0, 누수 0 | E2E | 🟢 green (3단계 리뷰 반영 재실행; 이전 run `20261201-132143-a08a`과 판정 같음) |
| REQ-104 | 게이트 커버리지 등록 | `verifyGateCoverage` | 빌드 계약 | 🟢 green |
| REQ-105 | 선택 가이드 근거 | 체크리스트, `DocDriftTest#selectionGuideCitesExistingCells` | manual+unit | 🟢 green |
| REQ-106 | 레포 README | `DocDriftTest` | unit | 🟢 green |

Coverage: 41/41 green (100%) — 대상: Must 39 + 미연기 Should 2. Could 1(REQ-103)은 분모 밖이며 3단계 REQ-142 실행으로 🟢가 됐다.

## 부록 A. 개정 1 리뷰 처리

| 지적 | 처리 |
|---|---|
| Fable I1, Sonnet — 저널 요약 검사와 gapReport:false 충돌 | 반영: REQ-075 3번째 기준, REQ-042 개정 |
| Fable I2·I3, Sonnet I2 — ignoreFailures로 INVALID 0·CTK 실패가 신호가 안 됨 | 반영: verifyReport 비교 검사(REQ-075 ④), REQ-094·097 |
| Fable I4, Sonnet I8 — workflow_dispatch 병합 전 불가 | 반영: PR 라벨 `run-compare` 트리거, `WorkflowContractTest`(REQ-100) |
| Fable I5, Sonnet I7 — fetchTools의 PR 게이트 네트워크 의존·arm64 고정·재현 훅 | 반영: `TOOLS_LOCK`·`TOOLS_BASE_URL` 오프라인 계약 단계, 아키텍처 도출, 실제 다운로드는 비교 job(REQ-085) |
| Fable I6, Sonnet I1 — alpine vs tc 이미지, shutdown hook 검증 | 반영: `HelperSweeper.sweep(…, tcImage)`, 정리 함수 직접 호출, SIGKILL은 누수 게이트(REQ-073) |
| Fable I7, Sonnet I6 — HarnessSelfTest 열거 | 반영: REQ-067 열거 기준, REQ-024 개정 정정 |
| Fable I8 — 개정 표 누락 | 반영: REQ-022·042·048·055·063 행 추가. 설계 6.0의 prepareMs → injectMs 재사용으로 역전파 |
| Fable I9 — DocDriftTest 범위 | 반영: REQ-055 개정, REQ-106 |
| Fable I10, Sonnet I9 — LATENCY 프로브·시간 예산 | 반영: REQ-086 종류별 표, baseline 상대 기준, 150초 상한 |
| Fable I11 — 로컬 설정의 selfTestTarget | 반영: 비공개 대상 명시 지정 허용, 의존성 전부 기동(REQ-086·103), 대상 없음 로드 오류(REQ-068) |
| Fable I12 — 고아 행위 10건 | 반영: abort(REQ-079), 훅 변수(REQ-071), verifyMode 저널(REQ-065·081), CTK 제약(REQ-097), compareReport 구성·필수 설정(REQ-094), allowZeroInvocations(REQ-086), S0 증거·타임아웃(REQ-077), hookTimeout(REQ-071), 보조 컨테이너 라벨(REQ-073), 최소/최대(REQ-105) |
| Fable I13 — n=1 셀 값 출처·설정 외 대상 | 반영: 비교 저장소는 반복 1도 attempts 1개(REQ-079), 렌더링은 저장소 전체·설정 합집합(REQ-095) |
| Fable I14 — status 3상태 | 반영: REQ-091, REQ-086 원복 기준 |
| Fable I15, Sonnet I3 — 누수 게이트 범위 | 반영: CI/로컬 분리, 호출마다 게이트, `--tc-image` 대조(REQ-099) |
| Fable I16, Sonnet I14 — REQ-101 측정 불가 | 반영: 81셀·INVALID 0·직전 runId 대비 변화 기록 |
| Fable I17, Sonnet I15 — REQ-102 비원자·업로드 | 반영: REQ-102/105/106 분리, 업로드는 DoD 절차 |
| Fable I18 — 레벨·식별자 불일치 | 반영: REQ-083 integration, 메서드명 부여, 태그 제외 검증 단계, REQ-103 🔵 |
| Fable I19, Sonnet I10 — REQ-092 부정 경로·우선순위 | 반영: 가짜 docker 단위 테스트, Must 승격. REQ-084도 Must |
| Fable I20 — 경계 사례 | 반영: prepare 실패 시 S0·정리, `StackContext.dependencies()`, 도달 가능한 동률 예, 경계값 |
| Fable I21 — CTK 라벨과 스윕 중복 | 반영: CTK는 `test-run`만, 스윕은 not-found 무시 |
| Sonnet I4 — 게이트 커버리지 | 반영: REQ-104 |
| Sonnet I5 — 메서드명 | 반영: 매트릭스 메서드 단위 |
| Sonnet I11 — Docker 필요 테스트를 Unit으로 분류 | 반영: 순수 함수(`VariantImages`, `StackVars`, `ServiceEnv`)로 분리, Docker 테스트는 HarnessSelfTest·ServiceSelfTest |
| Sonnet I12 — 결정적 서브셋 기대 verdict | 기각: verdict는 대상 앱의 결함 여부로 정해지는 측정값이고, 고정하면 "결함 수정 금지·검출 유지" 목적과 별개로 측정을 단언하게 된다. 대신 INVALID 0(attempts 포함)을 강제한다 |
| Sonnet I13 — 스크립트 로직 단위 테스트 | 반영: `AdapterScriptTest`(WireMock, 가짜 docker) |
| Sonnet I16 — 경계값 | 반영: REQ-080 |
| Sonnet I17 — verifyReport 저장소 단위 테스트 | 반영: REQ-075 매트릭스 |
| Argon I1 — 저널 요약 검사·실행 디렉터리 선택 혼선 | 반영: REQ-075(요약 검사 생략, 사본 존재 검사, meta.json의 cellStore로 실행 디렉터리 선택) |
| Argon I2 — CTK 실패 신호 | 반영: REQ-075 ⑤, REQ-097 |
| Argon I3 — strict 노후 검사가 buildImages·compare job에서 실행되지 않음 | 반영: REQ-083 실행 지점(`ServicePreconditionTest` 변형 포함, 스택 기동 전 enforce), 비교 job 세 태스크에 strict |
| Argon I4, Flash I1 — prepare 실패 생명주기 | 반영: `prepareFailure()` 보관, ScenarioRunner가 SPI만 INVALID(REQ-071) |
| Flash I2 — toxiproxy의 unit·verifyMode | 반영: SPI 기본 메서드, Toxiproxy 고정값(REQ-065) |
| Flash I3 — self-test는 셀을 만들지 않음 | 반영: REQ-068 기준 분리 |
| Flash I4 — 동률 순서 NS 누락 | 반영: REQ-079 |
| Flash I5 — 비교 검사 범위 | 반영: 이번 runId 계획 셀로 한정(REQ-075) |
| Flash I6 — 누수 명령 불일치 | 반영: REQ-099 명령 통일 |
