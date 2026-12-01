# spring-chaos-harness 1단계(설정 파일 + 주입기 SPI + 운영 정비) 요구사항명세

> 출처(design spec): [docs/superpowers/specs/2026-11-30-config-and-injector-spi-design.md](../specs/2026-11-30-config-and-injector-spi-design.md) (2026-11-30 승인, 개정 3)
> 개정 1(2026-11-30): 3벤더 리뷰 반영. 반영 내역은 부록 A.
> 개정 2(2026-11-30): 구현·마무리 리뷰 결과 역전파(REQ-028 근거 형식, REQ-052 트리거, REQ-061 INVALID 사유).
> 선행 명세: [2026-07-20 요구사항명세](2026-07-20-spring-chaos-harness-requirements.md) (REQ-001~016). 이 문서는 **REQ-017부터** 정의한다. ID는 재사용하지 않는다.
> 완료 정의(DoD): 커버리지 대상 요구사항(Must + 미연기 Should) 전부가 1개 이상의 통과 수용 테스트를 갖는다. 개정된 기존 REQ(아래 "기존 REQ 개정")도 green이어야 한다.

## 공통 용어
- **게이트**: `./gradlew test`. 태그 `HarnessSelfTest`·`Precondition`·`Unit`만 실행하며 항상 green이어야 한다.
- **리포트 실행**: `./gradlew chaosReport`. non-gating이며 셀을 산출한다.
- **셀**: (주입기, 배선, 도메인, 서비스, 시나리오 ID) 하나의 판정 결과. 셀 키 = `injector|wiring|domain|service|scenarioId`(설계 5.14-3).
- **`verifyReport`**: 리포트 실행 산출물을 검사하는 게이트 밖 Gradle 태스크(`ignoreFailures` 없음, 설계 5.14-5). `./gradlew chaosReport verifyReport`.
- **빌드 계약 스크립트**: `scripts/verify-build-contracts.sh`. Gradle 태스크 동작을 out-of-process로 검증한다(설계 5.14-6).
- **표기 규약**: 자동 수용 테스트는 `@DisplayName`에 REQ-ID를 넣는다. 수동·CI 검증은 매트릭스에 증거(run URL·SHA·runId·문서 절)를 남긴다.
- **공개 설정**: `config/ci-public.yaml`(petclinic만, 내용은 설계 5.14-1). **루트 설정**: `chaos-harness.yaml`(6개 대상). `-Pchaos.config` 미지정 시 기본은 루트 설정.
- **기준선**: 2026-08-10(`f2e996b`) 리포트의 74개 셀.

## 요구사항 목록

### A. 설정 파일 (G1)

### REQ-017 — YAML이 정의한 대상만 실행된다
- 유형: Functional / 우선순위: Must
- 설명: 대상 정의의 출처는 `-Pchaos.config`가 가리키는 YAML 파일 하나다. `Targets.java` 하드코딩은 없다.
- 수용기준:
  - Given petclinic만 정의한 설정, When 게이트를 실행, Then `ServicePreconditionTest`는 petclinic 1건만 실행한다.
  - Given 대상을 추가하거나 제외한 설정, When 다시 실행, Then Java를 고치지 않아도 실행 대상이 그 설정을 따른다.
  - Given `-Pchaos.config` 미지정, Then 루트 `chaos-harness.yaml`이 쓰인다. Given 존재하지 않는 경로 지정, Then `validateChaosConfig`가 그 경로를 담아 실패한다.
- 검증 레벨: E2E black-box(게이트 실행) + unit(`HarnessConfigTest`)

### REQ-018 — 구문 오류는 YAML 경로를 담은 오류로 즉시 실패한다
- 유형: Functional / 우선순위: Must
- 설명: 알 수 없는 키, 필수 필드 누락, primitive 자리의 null, 허용값 밖 enum(`db.kind`, `injectors.type`)은 모두 오류다. 기본값으로 메우지 않는다.
- 수용기준:
  - Given 위 4종 오류를 하나씩 담은 설정, When 설정을 로드, Then 예외 메시지에 설정 파일 경로, YAML 경로(예: `targets[0].port`), 기대값이 들어간다.
- 검증 레벨: unit

### REQ-019 — 의미 오류(참조 무결성)는 로드 시 실패한다
- 유형: Functional / 우선순위: Must
- 설명: 다음은 모두 오류다.
  - runs에서 정의되지 않은 대상·주입기를 참조
  - 대상이 갖지 않은 도메인을 runs에 지정(예: petclinic × REDIS)
  - 대상 이름 중복
  - command 주입기에서 FaultKind 누락
  - `runs[].wiring`에서 KAFKA에 `direct` 지정
  - `version`≠1
  - `source.dir`가 있는데 `source.build` 누락
  - SPI 도메인(DB/KAFKA/REDIS)이 있는 runs 항목에 `injectors` 누락, INSTANCE만 있는 항목에 `injectors` 지정
  - (비고) `source.dir`가 디스크에 없는 것은 설정 오류가 아니다(REQ-044의 대상별 빌드 실패)
- 수용기준:
  - Given 각 오류를 담은 설정, When 로드, Then 오류 종류와 YAML 경로가 담긴 예외가 난다.
- 검증 레벨: unit

### REQ-020 — 치환 문법이 규칙대로 동작한다
- 2단계 개정: [2단계 요구사항명세](2026-11-30-tool-comparison-requirements.md) "기존 REQ 개정" 표 참조.
- 유형: Functional / 우선순위: Must
- 설명: 치환 문법은 세 가지다. `${env:NAME[:-default]}`(허용 필드: `source.dir`, `env.*` 값), `${chaos.<var>}`(허용 필드: command argv, 그리고 `kafkaChain.payloadTemplate`), `$${`(이스케이프). 그 밖의 중괄호는 문자 그대로 둔다. argv 허용 변수는 `dep.container`, `dep.host`, `dep.port`, `service.container`, `fault.ms`, `fault.kbps`, `run.id`이고, `payloadTemplate`에서만 `uuid`, `now`를 추가로 쓸 수 있다.
- 수용기준:
  - Given 설계 문서의 `docker-pause` 예시(`{{.State.Paused}}` 포함), When 로드, Then 성공하고 argv에 `{{.State.Paused}}`가 그대로 남는다.
  - Given 미정의 `${chaos.foo}`, When 로드, Then 오류가 난다.
  - Given argv에 쓴 `${env:X}`, When 로드, Then 허용되지 않은 필드라는 오류가 난다.
  - Given `$${chaos.x}`, When 로드, Then 문자열 `${chaos.x}`가 된다.
  - Given 치환을 허용하지 않는 필드(예: `image`·`health`·`source.jarBuild`)에 쓴 `${…}`, When 로드, Then 그 필드 경로를 담은 오류가 난다(문자 그대로 통과하지 않는다). 그 필드의 `$${`는 `${`로 풀린다.
  - Given 환경변수가 없고 `${env:P:-../x}`, When 로드, Then `../x`가 된다.
  - Given 환경변수가 없고 기본값도 없는 `${env:P}`, When 로드, Then 오류가 난다.
  - Given 상대경로 `../spring-petclinic`을 `config/ci-public.yaml`에 쓴 경우, Then 하니스 레포 루트 기준으로 해석된다(설정 파일 위치 무관).
  - Given argv에 `${chaos.service.container}`를 쓴 주입기를 `infraOnly` self-test 조합에 쓰는 설정, When 로드, Then 오류가 난다.
  - Given `payloadTemplate`의 `${chaos.uuid}`, When 두 번 렌더링, Then 서로 다른 UUID가 나온다. argv의 `${chaos.uuid}`는 오류다.
- 검증 레벨: unit

### REQ-021 — 설정이 잘못되면 모든 실행 태스크가 실패하고 리포트는 바뀌지 않는다
- 유형: Functional / 우선순위: Must
- 설명: 설정 검증은 테스트 밖 `validateChaosConfig` 태스크가 한다. `test`·`chaosReport`·`buildImages`가 모두 이 태스크에 의존한다.
- 수용기준:
  - Given 알 수 없는 키가 있는 설정, When `./gradlew chaosReport -Pchaos.config=<그 파일>`, Then non-zero로 끝나고 `docs/reports/gap-cells.json`과 `docs/resilience-gap-report.md`의 내용이 실행 전과 바이트 단위로 같다.
  - 같은 설정으로 `./gradlew test`와 `./gradlew buildImages`도 각각 non-zero로 끝난다.
  - And `docs/injector-journal/**`도 바뀌지 않는다.
- 검증 레벨: E2E black-box(빌드 계약 스크립트. 게이트 안에서 Gradle을 중첩 실행하지 않는다)

### REQ-022 — 루트 설정이 기준선의 실행 범위를 재현한다
- 2단계 개정: [2단계 요구사항명세](2026-11-30-tool-comparison-requirements.md) "기존 REQ 개정" 표 참조.
- 유형: Functional / 우선순위: Must
- 설명: 루트 설정의 runs로 실행 계획을 세우면, 계획된 셀 키 집합이 기준선 74셀 키(이관 규칙 적용 후)를 모두 포함해야 한다. 추가 키는 명시한 7개뿐이어야 한다: `toxiproxy|proxied|DB|petclinic|S1b` 1개, `docker-pause|proxied|DB|petclinic|{S1,S1b,S2,S3,S5}` 5개, `docker-pause|direct|DB|petclinic|S1b` 1개.
- 수용기준:
  - Given 루트 설정, When 실행 계획(RunPlanner)을 산출, Then 계획된 키 = 기준선 74키 ∪ 위 7키(합계 81)이고, 그 밖의 키는 0개다.
  - And SPI 밖 셀(S6, I1~I4)은 주입기 축과 곱해지지 않고 대상당 1회 계획되며, injector·wiring이 `jdbc-side`/`direct`, `docker-api`/`n/a`로 고정된다.
- 검증 레벨: unit(`RunPlannerTest`, 실제 루트 설정 파일 사용)

### REQ-023 — K1/K2는 `kafkaChain`을 가진 대상에서만 돌고, 없으면 명시적으로 skip한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 공개 설정(analytics 없음), When 리포트 실행, Then K1/K2는 skip되고, 콘솔과 `build/chaos/<runId>/meta.json`의 `skipped[]`에 "kafkaChain 대상 없음으로 K1/K2 생략"이 남는다(`verifyReport`가 검사).
  - Given 루트 설정, When 실행 계획 산출, Then K1/K2가 analytics에 계획된다.
- 검증 레벨: unit + E2E(공개 설정 리포트 실행)

### B. 주입기 SPI (G2)

### REQ-024 — Toxiproxy 주입기가 6종 장애를 PG·MySQL 양쪽에서 정확히 주입하고 원복한다
- 2단계 개정: [2단계 요구사항명세](2026-11-30-tool-comparison-requirements.md) "기존 REQ 개정" 표 참조.
- 유형: Functional / 우선순위: Must
- 설명: 6종은 `DOWN_REFUSE`, `DOWN_BLACKHOLE`, `LATENCY`, `RESET`, `TIMEOUT`, `BANDWIDTH`다. 스택은 인프라 전용(`infraOnly`)이다.
- 수용기준:
  - Given `infraOnly(POSTGRES)`·`infraOnly(MYSQL)`(프로브 타임아웃은 REQ-054), When 각 종류를 주입, Then `verifyActive`=ACTIVE이고 프로브가 다음 판정식을 만족한다:

    | FaultKind | 주입 파라미터 | 판정식 |
    |---|---|---|
    | `DOWN_REFUSE` | — | 1초 미만에 예외 |
    | `DOWN_BLACKHOLE` | timeout toxic 0(무기한) | 2~5초 사이에 타임아웃 계열 예외(소켓 타임아웃 3초) |
    | `TIMEOUT` | 1000ms | 1~4초 사이에 연결 종료 예외 |
    | `LATENCY` | 1500ms | 예외 없이 성공하고 소요 1000ms 이상 |
    | `RESET` | 0ms | 3초 미만에 예외 |
    | `BANDWIDTH` | 50KB/s, 200KB 전송 | 소요 > 기준 소요 + 1000ms |
  - And close 후 `verifyClean`=INACTIVE이고 10초 안에 정상 쿼리가 성공한다.
  - And 같은 주입·원복을 2회 반복했을 때 두 번 모두 판정식 결과가 같다.
- 검증 레벨: E2E black-box(`HarnessSelfTest[toxiproxy × PG/MYSQL]`)

### REQ-025 — command 주입기가 `DOWN_BLACKHOLE`를 주입·검증·원복한다
- 2단계 개정: [2단계 요구사항명세](2026-11-30-tool-comparison-requirements.md) "기존 REQ 개정" 표 참조.
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `docker-pause` 주입기와 `infraOnly` 스택, When `DOWN_BLACKHOLE`를 주입, Then `verifyActive()`=ACTIVE이고 프로브는 REQ-024의 `DOWN_BLACKHOLE` 판정식을 만족한다.
  - When 핸들을 close, Then `verifyClean(DB)`=INACTIVE이고 10초 안에 정상 쿼리가 성공한다.
  - Given `verify`를 정의하지 않은 command 주입 항목, Then `verifyActive()`와 `verifyClean()`은 UNVERIFIED를 돌려준다.
- 검증 레벨: E2E black-box(`HarnessSelfTest[docker-pause]`)

### REQ-026 — 주입기는 미지원 장애에 `UnsupportedFaultException`을 낸다
- 2단계 개정: [2단계 요구사항명세](2026-11-30-tool-comparison-requirements.md) "기존 REQ 개정" 표 참조.
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `docker-pause`(LATENCY가 `unsupported`), When LATENCY를 주입, Then `UnsupportedFaultException`이 나고 컨테이너 상태는 바뀌지 않는다.
  - And `supported(DB)`는 {`DOWN_BLACKHOLE`}을 돌려준다.
- 검증 레벨: E2E black-box(self-test)

### REQ-027 — 연결 거부와 블랙홀은 서로 다른 시나리오로 기록된다
- 유형: Functional / 우선순위: Must
- 설명: S1은 `DOWN_REFUSE`, S1b는 `DOWN_BLACKHOLE`이다. 같은 이름의 시나리오가 주입기마다 다른 장애 의미를 갖지 않는다.
- 수용기준:
  - Given 공개 설정, When 리포트 실행 + `verifyReport`, Then `toxiproxy|proxied|DB|petclinic`은 S1·S1b 셀을 모두 갖는다.
  - And `docker-pause|proxied|DB|petclinic`은 S1·S2·S3·S5가 `N/S`이고 S1b는 판정 셀(pass 또는 red)이다.
  - And S1b 셀의 표시 라벨은 `S1b down-blackhole`이다.
- 검증 레벨: E2E black-box(리포트 실행 + `verifyReport`)

### REQ-028 — 판정식은 주입기와 무관하다
- 유형: Non-functional / 우선순위: Must
- 설명: 같은 시나리오의 minMet/idealMet 판정은 주입기와 무관한 단일 코드 경로로 계산된다.
- 수용기준:
  - Given 같은 `HttpProbe.Result`를 내는 두 테스트 주입기, When 같은 시나리오를 실행, Then 두 셀의 verdict·minMet·idealMet이 같다.
  - And 리포트 실행에서 petclinic S1b의 toxiproxy 셀과 docker-pause 셀의 근거가 모두 `HttpProbe.Result.evidence` 출력 패턴 중 하나와 일치한다: 응답형 `status=\d+ \(\d+ms, \d+B\)…`, 무응답형 `무한 hang…`, 연결 실패형 `연결 실패[…]`. 접미 표식 `(주입 미검증)`은 허용한다(`verifyReport`가 검사).
- 검증 레벨: unit(`ScenarioJudgeTest`) + E2E(`verifyReport`)

### REQ-029 — 주입기가 스택 구성에 기여할 수 있다(`customize`/`onStackStarted`)
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 테스트 주입기 `SidecarProbeInjector`, When 스택을 기동, Then 사이드카 컨테이너에 `test-run` 라벨이 붙어 있고, 서비스 컨테이너 env에 주입기가 지정한 값이 있으며, `onStackStarted`가 받은 `containerId("service")`가 실제 서비스 컨테이너 ID와 같다.
  - When 스택을 close, Then 사이드카도 남지 않는다.
- 검증 레벨: E2E black-box

### REQ-030 — DB·REDIS는 direct 배선을 선택할 수 있다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `wiring: {DB: direct}`인 스택(self-test), When 기동, Then 서비스 컨테이너의 `SPRING_DATASOURCE_URL` 호스트가 `db`(프록시 아님)이고 `StackContext.wiring(DB)`=`direct`다.
  - Given 공개 설정의 direct runs 항목, When 리포트 실행 + `verifyReport`, Then `docker-pause|direct|DB|petclinic|S1b` 셀이 존재한다.
  - Given KAFKA direct 지정, Then 설정 로드 시 오류가 난다(REQ-019).
- 검증 레벨: E2E black-box(self-test + `verifyReport`)

### REQ-031 — command 주입기는 명령을 쉘 없이 argv로 실행하고 프로세스 수명을 관리한다
- 유형: Non-functional / 우선순위: Must
- 설명: 쉘을 거치지 않고 argv로 실행한다. 출력은 파일로 리다이렉트한다. 타임아웃(기본 30초) 시 자식 프로세스까지 강제 종료한다. recover가 실패하면 1회 재시도한 뒤 `RestoreFailedException`을 낸다.
- 수용기준:
  - Given inject `["sh","-c","sleep 120 & wait"]`와 timeoutSeconds=2, When 주입, Then 3초 안에 `CommandTimeoutException`이 나고, 기록해 둔 프로세스와 자손 PID가 모두 종료되어 있다.
  - Given argv `["echo", "a;touch <@TempDir>/x"]`, When 실행, Then 파일이 생기지 않는다(쉘 해석 없음).
  - Given 항상 실패하는 recover, When close, Then recover가 2회 호출되고 `RestoreFailedException`이 난다.
  - Given 1MB를 출력하는 명령, When 실행, Then 교착 없이 끝나고 저널에는 앞 2KB만 남는다.
- 검증 레벨: unit/integration(`CommandInjectorTest`, 로컬 프로세스)

### C. 판정 결과 어휘와 원복 규칙 (G3)

### REQ-032 — 미지원 조합은 `N/S` 셀로 기록된다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 시나리오가 요구하는 FaultKind를 주입기가 지원하지 않음, When 실행, Then 프로브 없이 verdict=`NS` 셀이 남고, red 합계에 포함되지 않는다.
- 검증 레벨: unit(`ScenarioRunnerTest`, 가짜 주입기)

### REQ-033 — 비적용 조합은 `N/A` 셀로 기록된다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `db.lockTable`이 없는 대상, When S6 실행, Then verdict=`NA` 셀이 남는다(기존처럼 pass로 기록되지 않는다).
- 검증 레벨: unit

### REQ-034 — 주입 실패는 `INVALID(주입 실패)` 셀로 기록된다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 주입 직후 `verifyActive()`=INACTIVE를 반환하는 테스트 주입기, When 시나리오 실행, Then 프로브 없이 verdict=`INVALID` 셀이 남고 근거에 "주입 실패"가 들어간다.
  - And INACTIVE여도 핸들 close와 `verifyClean`은 수행된다.
  - Given `verifyActive()`=UNVERIFIED, Then 판정은 진행되고 근거에 "(주입 미검증)"이 붙는다.
- 검증 레벨: unit

### REQ-035 — 원복이 실패하면 측정한 셀은 유지하고 남은 시나리오는 `INVALID`로 기록하며 스택을 폐기한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 두 번째 시나리오의 원복에서 `RestoreFailedException`을 내는 테스트 주입기, When 실행 단위(대상 × 주입기)를 실행:
    - Then 첫 번째·두 번째 셀은 측정된 verdict를 유지하고, 두 번째 셀 근거에 `restore-failed`가 붙는다.
    - And 나머지 시나리오는 실행되지 않고 각각 `INVALID(선행 원복 실패)` 셀로 남는다.
    - And 스택 close가 호출된다.
  - Given `verifyClean`=UNVERIFIED이고 30초 안에 baseline에 복귀하지 못함, Then 위와 같이 처리한다.
- 검증 레벨: unit

### REQ-036 — 시나리오 경계마다 원복 상태를 스택 생존 중에 확인한다
- 2단계 개정: [2단계 요구사항명세](2026-11-30-tool-comparison-requirements.md) "기존 REQ 개정" 표 참조.
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given toxiproxy 리포트 실행, When 각 시나리오가 끝난 직후(스택 생존 중), Then `verifyClean`=INACTIVE(toxic 0개, 프록시 enabled)가 저널 원자료에 기록된다.
  - Given `verifyClean`=INACTIVE인데 30초 안에 baseline에 복귀하지 못하는 테스트 대상, When 실행, Then 남은 시나리오가 `INVALID(baseline 미복귀)`로 기록되고 근거가 주입기 원복 실패(`restore-failed`)와 구분된다.
  - 이 경계 규칙은 주입 직후 `verifyActive()`=INACTIVE로 끝난 시나리오에도 같이 적용된다.
- 검증 레벨: E2E black-box(`verifyReport`가 저널 원자료 검사) + unit(`ScenarioRunnerTest`)

### D. 리포트·저널 (G3, G7)

### REQ-037 — 셀은 verdict를 명시적으로 저장하고 합계를 verdict별로 센다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given PASS·RED·NS·NA·INVALID 셀이 섞인 저장소, When 렌더링, Then 각 행의 verdict 열이 저장값과 같다.
  - And 합계 줄이 `pass n / red n / N/S n / N/A n / INVALID n` 형식으로 정확하다.
- 검증 레벨: unit(`GapReportTest`)

### REQ-038 — 셀마다 출처 메타가 남는다
- 유형: Functional / 우선순위: Must
- 설명: 출처 메타는 `runId`, `injector`, `wiring`, `imageId`, `sourceRev`, `harnessSha`, `timestamp`다.
- 수용기준:
  - Given 리포트 실행, When `build/chaos/<runId>/cells.jsonl`을 확인, Then 모든 셀(N/S·N/A·INVALID 포함)에 위 필드가 비어 있지 않다. `source.dir`가 없고 이미지 라벨도 없는 대상의 `sourceRev`는 `unknown`이다.
  - Given 병합 저장소의 기준선 이관 셀, Then 출처가 REQ-040의 고정값이다.
- 검증 레벨: E2E black-box(`verifyReport`)

### REQ-039 — 병합 저장소와 렌더링은 왕복해도 정보를 잃지 않는다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 셀 저장소, When 저장 → 로드 → 저장, Then 두 JSON이 같다.
  - Given 같은 키의 새 셀, When 병합, Then 새 셀이 이긴다.
  - Given 현재 설정에 없는 대상의 셀, When 렌더링, Then 표에서 빠지고 "숨긴 셀 n개(설정 외 대상)"의 n이 정확하다.
  - And Markdown은 저장소에서만 생성되고 다시 파싱되지 않는다. 렌더링은 `chaosReport` 마지막 단계와 별도 태스크 `renderReport` 양쪽에서 같은 결과를 낸다.
- 검증 레벨: unit

### REQ-040 — 기준선 74셀이 손실 없이 이관된다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `docs/reports/2026-08-10-baseline.md`, When 이관기를 실행, Then 저장소에 74셀이 생기고 red 12개가 보존된다.
  - And injector가 다음과 같이 채워진다: S6은 `jdbc-side`, INSTANCE는 `docker-api`, 나머지는 `toxiproxy`.
  - And `N/A:` 근거가 있는 S6 셀 3개는 verdict=`NA`가 된다.
  - And scenarioId는 라벨의 첫 토큰(`S1`, `K2`, `I3` 등)이고, 라벨은 기준선 표기 그대로다.
  - And 출처 고정값: `runId=baseline-2026-08-10`, `harnessSha=f2e996b`, `wiring`은 S6 `direct`·INSTANCE `n/a`·나머지 `proxied`, `imageId=unknown`, `sourceRev=unknown`, `timestamp=2026-08-10T00:00:00Z`.
  - And 불변 스냅샷 `docs/reports/baseline-2026-08-10.json`이 생성된다.
- 검증 레벨: unit(실제 기준선 파일 사용)

### REQ-041 — 기준선 대비 변화가 셀 단위로 분류된다
- 유형: Functional / 우선순위: Must
- 설명: 비교 원본은 불변 스냅샷 `docs/reports/baseline-2026-08-10.json`이다. 분류는 설계 5.14-4 전이 표를 따른다: 유지(pass/red/N/A), 신규 red, 해소, 판정 불가(N/S·N/A·INVALID), 판정 변경, 미실행, 사라진 셀, 신규 셀.
- 수용기준:
  - Given 전이 표의 모든 칸을 하나씩 일으키는 기준선·현재 픽스처, When 렌더링, Then 변화 절의 각 셀 분류가 표와 같다.
  - And 현재 설정 외 대상의 셀은 변화 절에서 빠진다.
  - And 변화 절은 렌더링마다 다시 생성되고 저장소에 섞이지 않는다.
- 검증 레벨: unit

### REQ-042 — 주입기 저널: 원자료는 실행마다, 커밋 요약은 리포트 실행에서만 갱신된다
- 2단계 개정: [2단계 요구사항명세](2026-11-30-tool-comparison-requirements.md) "기존 REQ 개정" 표 참조.
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 게이트 실행, When 끝남, Then `build/chaos/<runId>/journal.jsonl`에 `source=selftest` 행이 있다. 행 스키마: runId, harnessSha, target, scenarioId, FaultKind, injectMs, recoverMs, verifyActive, verifyClean, error, source.
  - And `docs/injector-journal/**`는 바뀌지 않는다(CI에서 게이트 뒤 `git diff --exit-code docs/` 단계로 확인).
  - Given 리포트 실행, Then `docs/injector-journal/<injector>.md`가 다시 생성되며, 다음을 담는다: InjectionPoint, `customize`가 선언한 cap·사이드카·env, FaultKind별 건수, 주입·복구 소요 p50/p95, 실패·INVALID 건수와 대표 사유.
- 검증 레벨: E2E black-box(CI 단계 + `verifyReport`) + unit(`JournalTest#summaryAggregates`)

### REQ-043 — 최신 이미지로 루트 설정 리포트를 재실행해 리포트를 갱신한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - 전제: 로컬에 tainted 5개와 fork petclinic이 sibling으로 있고 작업트리가 clean하다(현재 workspace에는 `spring-petclinic` sibling이 없으므로 clone한다).
  - Given 모든 대상 이미지를 `buildImages`로 다시 빌드(strict 노후 0), When 루트 설정으로 리포트 실행 + `verifyReport`, Then `docs/resilience-gap-report.md`가 이번 runId 셀과 기준선 대비 변화 절을 담아 갱신된다.
  - And `해소` 셀이 있으면 원인 조사 결과가 리포트 하단 메모에 기록된다.
- 검증 레벨: E2E black-box(실행 결과물 확인)

### E. 이미지 빌드·노후 (G5)

### REQ-044 — `buildImages`는 설정 하나를 근거로 빌드하고, 부분 실패를 보고한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 공개 설정, When `./gradlew buildImages -Pchaos.config=config/ci-public.yaml`, Then `chaos-petclinic:local`이 jar 선빌드 → `app.jar` 복사 → 하니스 Dockerfile 순서로 빌드된다.
  - Given `-Pchaos.targets=petclinic`, Then 그 대상만 빌드된다.
  - Given 존재하지 않는 `source.dir`를 가진 대상이 섞인 설정, When 실행, Then 다른 대상은 빌드되고, 실패 목록을 출력하며 non-zero로 끝난다.
  - And `scripts/build-images.sh`는 래퍼로 동작한다: 인자는 대상 이름이고 옛 이름 `authuser`는 별칭이며, `PETCLINIC_DIR`를 계속 지원하고, 종료 코드와 실패 목록이 같다.
- 검증 레벨: E2E black-box(빌드 계약 스크립트)

### REQ-045 — 빌드한 이미지에 출처 라벨이 붙는다
- 유형: Functional / 우선순위: Must
- 설명: 라벨은 `org.opencontainers.image.revision`, `chaos.dirty`, `chaos.ref`, `chaos.dockerfile.sha`(하니스 Dockerfile 사용 시)다.
- 수용기준:
  - Given `buildImages` 완료, When `docker inspect`, Then 라벨 값이 소스 HEAD·작업트리 상태·브랜치(detached HEAD면 `detached`)·Dockerfile 해시와 같다.
- 검증 레벨: E2E black-box

### REQ-046 — 노후 이미지를 감지하고, strict 모드에서는 실패한다
- 유형: Functional / 우선순위: Must
- 설명: 노후 사유는 6가지다: 라벨 없음, revision≠현재 HEAD SHA, `source.ref`가 있는데 HEAD 브랜치 불일치(detached 포함), `chaos.dirty=true`, 현재 작업트리 dirty, Dockerfile 해시 불일치.
- 수용기준:
  - Given 임시 git 저장소 픽스처와 라벨을 조작한 테스트 이미지로 각 사유를 만든 경우, When `ImageFreshness` 점검, Then 해당 사유가 보고된다.
  - Given 노후 이미지, When strict 없이 점검, Then 경고만 남는다. Given `-Pchaos.strictImages=true`(테스트 JVM 시스템 속성으로 전달), Then 점검이 실패를 돌려준다.
  - Given `source.dir` 미지정, Then "점검 생략" 로그가 남는다.
  - Given `source.dir`을 설정했는데 그 디렉터리가 없음, Then 생략이 아니라 사유 "소스 디렉터리 없음"으로 노후이다(strict 면 실패, 아니면 경고).
  - And 테스트 이미지는 끝난 뒤 남지 않는다.
- 검증 레벨: integration(`ImageFreshnessTest`)

### F. 게이트·CI (G4)

### REQ-047 — 공개 설정만으로 게이트가 green이다(비공개 이미지 불필요)
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given petclinic 소스와 하니스만 있는 환경(tainted 이미지 없음), When `./gradlew buildImages test -Pchaos.config=config/ci-public.yaml`, Then BUILD SUCCESSFUL이다.
  - And `HarnessSelfTest`·`SqlFaultsSelfTest`는 `infraOnly` 스택만 쓰고, 서비스 스택이 필요한 게이트 테스트(`ServicePreconditionTest`, `LeakGateTest`, `InjectorExtensionSelfTest`)는 설정의 대상(공개 설정이면 petclinic)만 쓴다. 측정 방법: tainted 이미지가 없는 CI 공개 job에서 green.
- 검증 레벨: E2E black-box(로컬 + CI)

### REQ-048 — 게이트가 기대 테스트 클래스를 모두 실행했는지 검증한다
- 2단계 개정: [2단계 요구사항명세](2026-11-30-tool-comparison-requirements.md) "기존 REQ 개정" 표 참조.
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 게이트 완료, When `verifyGateCoverage`, Then 기대 목록의 모든 클래스가 JUnit XML에서 실행 1건 이상이다.
  - Given 기대 목록에 존재하지 않는 클래스를 추가한 임시 설정, Then 이 태스크가 실패한다(빌드 계약 스크립트).
  - And "실행됨"은 skip이 아닌 testcase가 1건 이상인 것이다. `-Ptags`나 `--tests` 필터(`--tests X`·`--tests=X` 두 형식)가 있으면 경고만 하고 생략한다.
- 검증 레벨: E2E black-box(빌드 계약 스크립트)

### REQ-049 — 스택 종료 후 `test-run` 컨테이너·이미지 잔존이 0이다
- 유형: Non-functional / 우선순위: Must
- 수용기준:
  - Given 게이트 또는 리포트 실행 완료, When `build/chaos/run-ids.txt`의 id 전부에 대해 `label=test-run=<id>` 필터로 컨테이너·네트워크·이미지를 조회, Then 모두 0건이다.
  - And CI 단계에서는 전용 러너이므로 키 단독 필터(`label=test-run`) 0건도 확인한다.
- 검증 레벨: E2E black-box(`LeakGateTest` 확장 + CI 단계)

### REQ-050 — CI가 게이트를 실제로 실행한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `gate.yml`(트리거: main push, PR, 수동), When 실행, Then 단계가 다음 순서로 수행되고 job이 green이다: JDK 21 → 하니스와 fork petclinic을 sibling 경로로 체크아웃 → `buildImages test`(공개 설정, strict) → `verifyGateCoverage` → 빌드 계약 스크립트 → `git diff --exit-code docs/` → 누수 0 확인.
- 검증 레벨: E2E(CI 실행 기록)

### REQ-051 — 시크릿이 없으면 tainted 게이트는 건너뛴 사실을 남기고 이후 단계를 생략한다
- 유형: Functional / 우선순위: Must
- 설명: GitHub Actions는 job 수준 `if`에서 `secrets`를 쓸 수 없고, skip된 job은 summary를 쓸 수 없다. 그래서 tainted job은 항상 시작하고, 첫 step이 env로 시크릿 유무를 판정한다.
- 수용기준:
  - Given `TAINTED_READ_TOKEN` 없음, When `gate.yml` 실행, Then tainted job의 첫 step이 job summary에 "tainted 게이트 건너뜀: 시크릿 없음"을 쓰고, 이후 step은 조건으로 생략되며, job은 성공으로 끝난다.
- 검증 레벨: E2E(CI 실행 기록)

### REQ-064 — 시크릿이 있으면 tainted 5개를 체크아웃하고 루트 설정으로 게이트를 실행한다
- 유형: Functional / 우선순위: Should
- 설명: 사용자가 저장소에 `TAINTED_READ_TOKEN`을 등록해야 확인할 수 있다. 등록되지 않았으면 🔵 연기(분모 제외)로 표시한다.
- 수용기준:
  - Given 시크릿 있음, When `gate.yml` 실행, Then tainted 5개가 sibling 경로에 체크아웃되고 루트 설정 게이트가 green이다.
- 검증 레벨: E2E(CI 실행 기록)

### REQ-052 — 리포트 실행 CI job은 수동이며 산출물을 artifact로 남긴다
- 유형: Functional / 우선순위: Should
- 수용기준:
  - Given `workflow_dispatch` 또는 PR 라벨 `run-report`로 chaosReport job 실행, When 끝남, Then `build/chaos/**`와 렌더링된 리포트가 artifact로 업로드된다. (`workflow_dispatch`는 워크플로가 기본 브랜치에 있어야 동작하므로 병합 전 증거는 라벨 run이다.)
- 검증 레벨: E2E(CI 실행 기록)

### REQ-053 — SonarQube 워크플로가 JDK 21을 쓴다
- 유형: Non-functional / 우선순위: Should
- 수용기준:
  - Given `sonar.yml`, When 실행, Then `setup-java`가 21이고 빌드 단계가 툴체인 불일치 없이 성공한다.
- 검증 레벨: E2E(CI 실행 기록)

### REQ-054 — self-test는 장애가 어떤 형태여도 유한 시간 안에 끝난다
- 유형: Non-functional / 우선순위: Must
- 수용기준:
  - Given 블랙홀·타임아웃 장애, When self-test 실행, Then 주입~원복 확인 구간이 30초 안에 끝난다(`assertTimeoutPreemptively`. `infraOnly` 스택 기동은 클래스 단위 `@BeforeAll`이라 포함하지 않는다).
  - And `probeConnection()`의 타임아웃이 엔진별 단위로 설정되어 있다: MySQL `connectTimeout=3000&socketTimeout=3000`(ms), PostgreSQL `connectTimeout=3&socketTimeout=3`(초).
- 검증 레벨: E2E black-box

### G. 문서 (G8, G9)

### REQ-055 — 문서가 참조하는 Gradle 태스크·테스트가 실재한다
- 2단계 개정: [2단계 요구사항명세](2026-11-30-tool-comparison-requirements.md) "기존 REQ 개정" 표 참조.
- 유형: Functional / 우선순위: Must
- 설명: 스캔 범위(파일 열거): `README.md`·`docs/db-chaos-guide.md`(2단계에서 `docs/tool-comparison/README.md` 추가)는 파일 전체, 요구사항명세(`docs/superpowers/requirements/2026-07-20-spring-chaos-harness-requirements.md`, 이 문서, 2단계에서 [2단계 요구사항명세](2026-11-30-tool-comparison-requirements.md) 추가)는 `## 추적 매트릭스`·`## 기존 REQ 개정` **절**만 본다. 절은 그 제목 줄부터 다음 `## ` 제목 전까지이며 표뿐 아니라 절 안의 문장도 포함한다(제목이 없는 문서는 스캔할 줄이 없다). 제외: specs/plans 하위, 자동 생성물, `doc-drift:ignore` 마커가 줄 안 어디든 있는 줄. 인식 대상: `./gradlew <task>`, 그리고 `…Test` 접미사 + 선택적 `#method` 백틱 식별자. `[파라미터]` 접미는 떼고 메서드명만 확인한다.
- 수용기준:
  - Given 현재 문서, When `DocDriftTest`, Then 참조 위반이 0건이다.
  - Given 존재하지 않는 `./gradlew fooBar`를 README에 넣은 픽스처, Then 위반 1건이 보고된다.
- 검증 레벨: unit

### REQ-056 — 문서 드리프트 정정이 반영된다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 정정 후 문서, Then 다음이 모두 반영되어 있다:
    - 2026-07-20 명세 매트릭스의 테스트·태스크명이 현재 코드와 같다.
    - REQ-014~016 행이 있다.
    - `#{a,b}*` 같은 축약 표기를 풀어 썼다.
    - `db-chaos-guide.md`가 `chaosReport`를 안내한다.
    - README가 설정 파일, 주입기, CI, quickstart, fork URL을 설명한다.
  - And REQ-055가 green이다.
- 검증 레벨: unit(`DocDriftTest`) + 리뷰

### REQ-057 — 외부인이 README만으로 공개 대상 quickstart를 완주한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 이 프로젝트 맥락이 없는 서브에이전트와 빈 디렉터리, When 기능 브랜치(`feat/config-injector-spi`) 기준 README의 Quickstart만 따라 수행, Then 게이트가 green이고 리포트 파일에 petclinic 셀이 생성된다.
  - And 수행 기록과 반영한 README 수정이 `docs/onboarding-check-2026-11.md`에 남는다.
- 검증 레벨: 수동 E2E

### REQ-058 — README가 command 주입기의 신뢰 경계를 명시한다
- 유형: Non-functional / 우선순위: Should
- 수용기준:
  - Given README, Then "설정 파일이 임의 명령을 실행하므로 신뢰 경계 안에서만 사용한다"는 내용과 argv·치환 화이트리스트 규칙이 있다.
- 검증 레벨: 리뷰(`DocDriftTest`에 문자열 존재 검사 포함)

### H. 개정 1 추가 요구

### REQ-059 — `verifyReport`가 리포트 산출물을 엄격히 검사한다
- 2단계 개정: [2단계 요구사항명세](2026-11-30-tool-comparison-requirements.md) "기존 REQ 개정" 표 참조.
- 유형: Functional / 우선순위: Must
- 설명: 게이트 밖이고 `ignoreFailures`가 없다. 입력은 최신 `build/chaos/<runId>/`와 병합 저장소다. 검사 항목은 REQ-023·027·028·030·036·038·042와, 이번 실행 셀(키별 마지막 기록)이 설정의 셀 저장소에 같은 runId·verdict로 병합돼 있는지(저장소 교차 확인)다.
- 수용기준:
  - Given 정상 산출물 픽스처, When 검증 로직 실행, Then 위반 0건.
  - Given 각 항목을 하나씩 위반한 픽스처, Then 해당 위반이 보고되고 태스크가 non-zero로 끝난다.
  - Given 산출물이 없음(`chaosReport` 미실행), Then "산출물 없음" 오류로 실패한다(통과로 보지 않음).
- 검증 레벨: unit(`ReportVerifierTest`, 픽스처) + E2E(`./gradlew chaosReport verifyReport`)

### REQ-060 — 실행 계획상 대상이 0건인 도메인의 시나리오는 오류 없이 skip된다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 공개 설정(KAFKA·REDIS 대상 없음), When 리포트 실행, Then `KafkaFaultScenarioTest`·`RedisFaultScenarioTest`·`KafkaChainScenarioTest`가 JUnit 인자 0건 오류 없이 끝나고, `meta.json`의 `skipped[]`에 도메인별로 기록된다.
- 검증 레벨: E2E black-box(`verifyReport`)

### REQ-061 — baseline 확립 실패는 `INVALID(baseline 실패)` 셀로 기록된다
- 유형: Functional / 우선순위: Must
- 설명: 옛 동작(Assumption skip)은 병합 저장소에 과거 셀이 현재 결과처럼 남게 만든다. 그래서 대체한다.
- 수용기준:
  - Given baseline 프로브가 응답하지 않는 테스트 대상, When 실행 단위 실행, Then 그 단위에 계획된 모든 셀이 `INVALID(baseline 실패)`로 기록된다.
  - Given 시나리오 본문 예외, When 실행, Then 기록되지 않은 계획 셀이 `INVALID(시나리오 실행 오류: …)`로 남고(이미 측정한 셀은 유지) 리포트에서 사라지지 않는다. 사유 목록은 설계 5.14-18. (스택 기동 실패도 같은 `fillMissing` 경로로 `INVALID(스택 기동 실패: …)`를 남기지만, Docker 없이 재현할 수 없어 단위 테스트는 본문 예외 경로로 검증한다.)
- 검증 레벨: unit(`ScenarioRunnerTest#baselineFailureRecordsInvalid`)

### REQ-062 — 공개 대상 서비스 스택에서 DB 장애가 프록시를 거쳐 서비스에 도달함을 실증한다
- 유형: Functional / 우선순위: Must
- 설명: 기존 REQ-002의 서비스 수준 실증을 게이트에 유지한다(self-test가 `infraOnly`로 옮겨가므로).
- 수용기준:
  - Given 공개 대상 스택, When DB `DOWN_REFUSE` 주입, Then 서비스 `stimulus` 엔드포인트가 baseline과 다른 결과(5xx 또는 타임아웃)를 낸다.
  - When 원복, Then 30초 안에 baseline에 복귀한다.
- 검증 레벨: E2E black-box(`ServicePreconditionTest#dbFaultReachesServiceThroughProxy`)

### REQ-063 — 셀 키는 시나리오 ID 기반이고 라벨은 별도 필드다
- 2단계 개정: [2단계 요구사항명세](2026-11-30-tool-comparison-requirements.md) "기존 REQ 개정" 표 참조.
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 새 실행 셀, Then `scenarioId`는 `S1`·`S1b`·`S2`~`S6`·`K1`·`K2`·`I1`~`I4` 중 하나이고, 표시 라벨은 기준선 표기(`S1 down`, `K2 catch-up-after-outage` 등)와 같다.
  - Given 기준선 이관 셀과 새 실행 셀이 같은 (injector, wiring, domain, service, scenarioId), When 병합, Then 하나의 키로 합쳐진다.
- 검증 레벨: unit(`GapReportTest#keyUsesScenarioId`)

## 기존 REQ 개정 (2026-07-20 명세)
아래 기존 REQ는 수용 테스트가 바뀐다. 2026-07-20 명세 매트릭스에 "개정 → 2026-11-30 명세" 표시를 하고, 새 테스트를 가리키게 고친다. 이 REQ들도 완료 정의에 포함된다.

| 기존 REQ | 변경 | 새 수용 테스트 |
|---|---|---|
| REQ-001 | "6서비스" → 설정의 대상 전부 | `ServicePreconditionTest#stack_starts_and_baseline_ok`(설정 기반) |
| REQ-002 | 서비스 수준 실증은 공개 대상 스택에서 유지, 프로브 수준 실증은 `infraOnly`로 | `ServicePreconditionTest#dbFaultReachesServiceThroughProxy`(REQ-062) + `HarnessSelfTest#faultSymptoms` |
| REQ-003 | 5종 → 6종(`DOWN_REFUSE`/`DOWN_BLACKHOLE` 분리), 대상 `infraOnly(PG/MYSQL)` × 주입기, 판정식은 REQ-024 표 | `HarnessSelfTest#faultSymptoms` |
| REQ-004/009 | 대상 `infraOnly(PG/MYSQL)` × 주입기. 복구 상한 10초 | `HarnessSelfTest#faultSymptoms` |
| REQ-005 | 비공개 COMMUNITY → `infraOnly(MYSQL)` | `SqlFaultsSelfTest#mysqlSqlFaults`, `#pgSqlFaults` |
| REQ-006a~e | `Faults` → SPI 경유 | `DbFaultScenarioTest#scenarios` |
| REQ-006f | S6 비적용 셀 → `N/A` | `DbFaultScenarioTest#scenarios` + REQ-033 |
| REQ-007 | `N/S`/`N/A`/`INVALID` 분리 추가, baseline 실패는 Assumption skip 대신 `INVALID(baseline 실패)` | REQ-032~035·061 테스트 |
| REQ-008 | 병합 저장소 + 렌더링 | REQ-037~041 테스트 |
| REQ-010 | 옛 태스크명 → `chaosReport`, `Unit` 태그 | `BuildTaskTest#tagContract`(Unit 포함) | <!-- doc-drift:ignore -->
| REQ-012 | 스크립트 → `buildImages`(Should → Must인 REQ-044로 승격). 기존 이미지 재사용 수용기준은 유지(빌드는 명시 실행할 때만) | REQ-044 |
| REQ-013 | 컨테이너 + 네트워크 + 이미지 잔존, run id 범위 필터 | `LeakGateTest#noResidualContainers` + REQ-049 |
| REQ-014~015 | SPI 경유(Kafka/Redis), 대상 0건 skip(REQ-060) | `KafkaFaultScenarioTest`, `KafkaChainScenarioTest`, `RedisFaultScenarioTest` |
| REQ-016 | INSTANCE는 SPI 밖 유지. 셀 injector·wiring을 `docker-api`/`n/a`로 고정, 대상 집합은 설정의 runs | `InstanceFaultScenarioTest` |

## 추적 매트릭스
| REQ-ID | 요구사항 | 수용 테스트 | Level | Status |
|--------|----------|-------------|-------|--------|
| REQ-017 | YAML 대상만 실행 | `HarnessConfigTest#loadsOnlyConfiguredTargets`, `ServicePreconditionTest`(공개 설정) | E2E+unit | 🟢 green |
| REQ-018 | 구문 오류 즉시 실패 | `HarnessConfigTest#syntaxErrorsReportYamlPath` | unit | 🟢 green |
| REQ-019 | 의미 오류 실패 | `HarnessConfigTest#semanticErrorsReportYamlPath` | unit | 🟢 green |
| REQ-020 | 치환 문법 | `HarnessConfigTest#substitutionRules`, `HarnessConfigTest#substitutionInLiteralFieldsRejected` | unit | 🟢 green |
| REQ-021 | 설정 오류 시 태스크 실패·리포트 불변 | `scripts/verify-build-contracts.sh`(invalid-config 단계) | E2E | 🟢 green |
| REQ-022 | 기준선 실행 범위 재현 | `RunPlannerTest#rootConfigReproducesBaselineScope` | unit | 🟢 green |
| REQ-023 | K1/K2 skip 명시 | `RunPlannerTest#kafkaChainOnlyForConfiguredTargets`, `ReportVerifierTest#kafkaChainSkipRecorded` | unit+E2E | 🟢 green |
| REQ-024 | Toxiproxy 6종 × PG/MySQL | `HarnessSelfTest#faultSymptoms[toxiproxy]` | E2E | 🟢 green |
| REQ-025 | command DOWN_BLACKHOLE | `HarnessSelfTest#faultSymptoms[docker-pause]` | E2E | 🟢 green |
| REQ-026 | 미지원 → 예외 | `HarnessSelfTest#unsupportedFaultThrows` | E2E | 🟢 green |
| REQ-027 | 거부/블랙홀 분리 | `ReportVerifierTest#s1AndS1bDistinct` + `verifyReport` 실행 | E2E | 🟢 green |
| REQ-028 | 판정식 주입기 무관 | `ScenarioRunnerTest#sameObservationSameVerdictAcrossInjectors`, `ScenarioJudgeTest#sameProbeSameVerdictAcrossInjectors`, `ReportVerifierTest#evidenceFormatMatches` | unit+E2E | 🟢 green |
| REQ-029 | customize 확장점 | `InjectorExtensionSelfTest#sidecarCustomization` | E2E | 🟢 green |
| REQ-030 | direct 배선 | `InjectorExtensionSelfTest#directWiringDb`, `ReportVerifierTest#directCellExists` | E2E | 🟢 green |
| REQ-031 | command 프로세스 관리 | `CommandInjectorTest#timeoutKillsDescendants`, `CommandInjectorTest#noShellInterpretation`, `CommandInjectorTest#recoverRetriedOnce`, `CommandInjectorTest#largeOutputNoDeadlock` | unit | 🟢 green |
| REQ-032 | N/S 셀 | `ScenarioRunnerTest#unsupportedRecordsNs` | unit | 🟢 green |
| REQ-033 | N/A 셀 | `ScenarioRunnerTest#notApplicableRecordsNa` | unit | 🟢 green |
| REQ-034 | 주입 실패 INVALID | `ScenarioRunnerTest#injectionInactiveRecordsInvalid` | unit | 🟢 green |
| REQ-035 | 원복 실패 처리 | `ScenarioRunnerTest#restoreFailureKeepsMeasuredAndInvalidatesRest` | unit | 🟢 green |
| REQ-036 | 경계 원복 확인·미복귀 | `ReportVerifierTest#verifyCleanRecordedPerScenario`, `ScenarioRunnerTest#baselineNotRecoveredInvalidatesRest`, `#inactiveChecksCleanAndBaseline` | E2E+unit | 🟢 green |
| REQ-037 | verdict 명시·합계 | `GapReportTest#verdictStoredAndTotalsPerVerdict` | unit | 🟢 green |
| REQ-038 | 셀 출처 메타 | `ReportVerifierTest#cellsHaveProvenance` | E2E | 🟢 green |
| REQ-039 | 저장소 왕복·숨김 | `GapReportTest#roundTripAndHiddenCount`, `RenderReportCliTest#chaosReportFinalEqualsRenderReport` | unit | 🟢 green |
| REQ-040 | 기준선 이관 | `BaselineMigrationTest#migrates74CellsWith12Red` | unit | 🟢 green |
| REQ-041 | 변화 분류 | `GapReportTest#changeClassification` | unit | 🟢 green |
| REQ-042 | 저널 원자료·요약 | CI `git diff --exit-code docs/` 단계, `ReportVerifierTest#journalSummaryGenerated`, `JournalTest#summaryAggregates`, `JournalTest#summaryCountsInvalidRows` | E2E+unit | 🟢 green |
| REQ-043 | 최신 이미지 재실행 | 실행 결과물(`docs/resilience-gap-report.md` runId·변화 절) | E2E | 🟢 green |
| REQ-044 | buildImages 단일 근거·부분 실패 | `scripts/verify-build-contracts.sh`(build-images 단계) | E2E | 🟢 green |
| REQ-045 | 이미지 라벨 | `ImageFreshnessTest#builtImageHasLabels` | E2E | 🟢 green |
| REQ-046 | 노후 감지·strict | `ImageFreshnessTest#staleWhenNoLabels`, `ImageFreshnessTest#staleWhenNewCommit`, `ImageFreshnessTest#staleWhenRefMismatch`, `ImageFreshnessTest#staleWhenBuiltDirty`, `ImageFreshnessTest#staleWhenWorktreeDirty`, `ImageFreshnessTest#staleWhenHarnessDockerfileChanged`, `ImageFreshnessTest#strictFailsWarnOtherwise`, `ImageFreshnessTest#skipsWhenNoSourceDir`, `ImageFreshnessTest#missingSourceDirIsStaleNotSkipped`, `ImageFreshnessTest#detachedRefLabel` | integration | 🟢 green |
| REQ-047 | 공개 설정 게이트 green | 게이트 실행(공개 설정) | E2E | 🟢 green |
| REQ-048 | 게이트 실행 커버리지 | `scripts/verify-build-contracts.sh`(gate-coverage 단계) | E2E | 🟢 green |
| REQ-049 | 컨테이너·이미지 잔존 0 | `LeakGateTest#noResidualContainers`(확장), CI 누수 단계 | E2E | 🟢 green |
| REQ-050 | CI 게이트 실행 | `gate.yml` 실행 기록 | E2E | 🟢 green |
| REQ-051 | 시크릿 없음 분기 | `gate.yml` 실행 기록 | E2E | 🟢 green |
| REQ-052 | chaosReport 수동 job | `gate.yml` workflow_dispatch 실행 기록 | E2E | 🟢 green |
| REQ-053 | Sonar JDK 21 | `sonar.yml` 실행 기록 | E2E | 🟢 green |
| REQ-054 | self-test 유한 시간 | `HarnessSelfTest`(preemptive timeout) | E2E | 🟢 green |
| REQ-055 | 문서 참조 실재 | `DocDriftTest#referencesExist`, `DocDriftTest#detectsMissingTask` | unit | 🟢 green |
| REQ-056 | 드리프트 정정 | `DocDriftTest` + 리뷰 | unit | 🟢 green |
| REQ-057 | 외부인 quickstart | `docs/onboarding-check-2026-11.md` | 수동 E2E | 🟢 green |
| REQ-058 | 신뢰 경계 명시 | `DocDriftTest#readmeStatesTrustBoundary` | unit | 🟢 green |
| REQ-059 | verifyReport 엄격 검사 | `ReportVerifierTest#detectsEachViolation`, `ReportVerifierTest#failsWhenNoArtifacts`, `ReportVerifierTest#storeCrossChecked` + `verifyReport` 실행 | unit+E2E | 🟢 green |
| REQ-060 | 0건 도메인 skip | `ReportVerifierTest#emptyDomainsSkippedRecorded` + 공개 설정 리포트 실행 | E2E | 🟢 green |
| REQ-061 | baseline 실패·실행 오류 INVALID | `ScenarioRunnerTest#baselineFailureRecordsInvalid`, `ScenarioClassSupportTest#unrecordedScenariosBecomeInvalid`, `ScenarioClassSupportTest#partialCellsSurviveBodyFailure`, `ScenarioRunnerTest#exceptionAfterInjectStillRestores` | unit | 🟢 green |
| REQ-062 | 서비스 경유 실증 | `ServicePreconditionTest#dbFaultReachesServiceThroughProxy` | E2E | 🟢 green |
| REQ-063 | 시나리오 ID 키 | `GapReportTest#keyUsesScenarioId` | unit | 🟢 green |
| REQ-064 | 시크릿 있음 경로 | `gate.yml` 실행 기록 | E2E | 🔵 deferred(사용자 결정 2026-11-30) |

Coverage: 47/47 green (100%) — 대상: Must 44 + 미연기 Should 3. 제외: REQ-064(Should, 🔵 연기, 사용자 결정 2026-11-30).

### 검증 증거 (2026-11-30)
- 게이트(공개 설정): `./gradlew test -Pchaos.config=config/ci-public.yaml` green, `verifyGateCoverage` OK. 로컬과 CI 모두.
- 게이트(루트 설정, strict 노후 점검): `./gradlew buildImages test -Pchaos.strictImages=true` green, 이미지 6/6 빌드.
- 리포트(루트 설정): `./gradlew chaosReport verifyReport` → `verifyReport: OK`, 실행 `20261130-161828-885e`, 81셀(pass 60 / red 14 / N/S 4 / N/A 3 / INVALID 0).
- 빌드 계약: `scripts/verify-build-contracts.sh` 11/11 PASS. 누수: `scripts/verify-no-leaks.sh` 0.
- 외부인 quickstart(REQ-057): 맥락 없는 에이전트가 빈 디렉터리에서 완주, 실행 `20261130-154723-9860` — `docs/onboarding-check-2026-11.md`.
- CI(REQ-050·051·052): GitHub Actions run 46362103259(커밋 639e343) — gate·report(PR 라벨 `run-report`)·tainted(시크릿 없음 경로) 성공. REQ-053: SonarQube 워크플로 run 46362082084 성공(JDK 21). 개정 기존 REQ(001~016)는 별도로 green 유지 필수.

## 비고
- "시크릿 있음" 경로는 REQ-064(Should)로 분리했다. 사용자가 `TAINTED_READ_TOKEN`을 등록하지 않으면 🔵 연기로 표시한다.
- 설계 문서 6장의 E# ↔ REQ 후보 번호는 이 명세의 번호로 대체한다(E1→REQ-017~021, E2→REQ-047·048, E3→REQ-024, E4→REQ-025·026, E5→REQ-032~035, E6→REQ-027·028, E7→REQ-037·039·040, E8→REQ-045·046, E9→REQ-041, E10→REQ-055, E11→REQ-036·049, E12→REQ-029·030, E13→REQ-057, E14→REQ-044).

## 부록 A. 리뷰 반영 내역 (개정 1)
| 출처 | 지적 | 처리 |
|---|---|---|
| Fable I1 / Gemini I1 | direct 배선 요청 경로 없음, 셀 키 충돌 | 반영: `runs[].wiring`, 키에 wiring 포함, 추가 7키 열거(REQ-019·022·030, 설계 5.14-2·3) |
| Fable I2 / Gemini I3·I4 | 시나리오 라벨 vs ID, SPI 밖 셀 injector, 이관 출처값 | 반영: REQ-063, REQ-022·038·040, 설계 5.14-3 |
| Fable I3 / Gemini I6 | 산출물 검사 테스트의 실행 위치 | 반영: `verifyReport` 태스크(REQ-059), 공개 설정 내용 고정(설계 5.14-1·5) |
| Fable I4 | 변화 분류가 PASS/RED만 다룸 | 반영: 전이 표(설계 5.14-4), REQ-041 |
| Fable I5 | job skip 시 summary 불가, 미검증 green | 반영: REQ-051 수정, REQ-064 분리 |
| Fable I6 | 라벨 키 단독 필터 | 반영: run id 범위 필터 + 네트워크(REQ-049) |
| Fable I7 / Gemini I7 | 증상 임계 없음, 드라이버 단위 | 반영: REQ-024 판정식 표, REQ-054 단위 |
| Fable I8 | hang 셀에 근거 형식 없음 | 반영: evidence 패턴(REQ-028) |
| Fable I9 / Gemini I5 | 매트릭스의 축약 표기, 스캔 범위 | 반영: 풀어 씀, 파일 열거, 마커 규칙(REQ-055) |
| Fable I10 / Gemini I8 | 설계 고아 항목 | 반영: REQ-019·020·039·042·044·046, 설계 5.14-8·13·16 |
| Fable I11 | 기존 REQ 개정 내용 불충분 | 반영: 개정 표 상세화, REQ-061·062 |
| Fable I12 | baseline 미복귀, INACTIVE 후 close | 반영: REQ-034·036 |
| Fable I13 | 기본 설정 경로 | 반영: REQ-017, REQ-044 명령 |
| Fable I14 | 스크립트 인자명, source.dir 미존재 분류 | 반영: REQ-019 비고, REQ-044 |
| Fable I15 | 게이트 안 Gradle 중첩 실행 | 반영: 빌드 계약 스크립트(REQ-021·044·048), 설계 5.14-6·7 |
| Fable I16 | 자손 없는 sleep, 고정 경로 | 반영: REQ-031 픽스처. 분할은 하지 않음(한 클래스의 계약 묶음, 매트릭스에서 메서드별로 추적) |
| Fable I17~I22 | 출처 허용값, infraOnly 문구, 메타 위치, 노후 픽스처, 증거 형식, 분류 | 반영: REQ-038·047·023·046, 표기 규약, REQ-018·021 |
| Gemini I2 | 대상 0건 시 JUnit 파라미터 오류 | 반영: REQ-060, 설계 5.14-9 |
| GPT-OSS I1~ | 클래스·파일이 아직 없음 | 기각: 명세 단계에서 미구현은 결함이 아님 |
