# spring-chaos-harness 1단계(설정 파일 + 주입기 SPI + 운영 정비) 요구사항명세

> 출처(design spec): [docs/superpowers/specs/2026-11-30-config-and-injector-spi-design.md](../specs/2026-11-30-config-and-injector-spi-design.md) (2026-11-30 승인, 개정 2)
> 선행 명세: [2026-07-20 요구사항명세](2026-07-20-spring-chaos-harness-requirements.md) (REQ-001~016). 이 문서는 **REQ-017부터** 정의한다. ID는 재사용하지 않는다.
> 완료 정의(DoD): 커버리지 대상 요구사항(Must + 미연기 Should) 전부가 1개 이상의 통과 수용 테스트를 갖는다. 개정된 기존 REQ(아래 "기존 REQ 개정")도 green이어야 한다.

## 공통 용어
- **게이트**: `./gradlew test`. 태그 `HarnessSelfTest`·`Precondition`·`Unit`만 실행하며 항상 green이어야 한다.
- **리포트 실행**: `./gradlew chaosReport`. non-gating이며 셀을 산출한다.
- **셀**: (주입기, 도메인, 서비스, 시나리오) 하나의 판정 결과.
- **공개 설정**: `config/ci-public.yaml`(petclinic만). **루트 설정**: `chaos-harness.yaml`(6개 대상).
- **기준선**: 2026-08-10(`f2e996b`) 리포트의 74개 셀.

## 요구사항 목록

### A. 설정 파일 (G1)

### REQ-017 — YAML이 정의한 대상만 실행된다
- 유형: Functional / 우선순위: Must
- 설명: 대상 정의의 출처는 `-Pchaos.config`가 가리키는 YAML 파일 하나다. `Targets.java` 하드코딩은 없다.
- 수용기준:
  - Given petclinic만 정의한 설정, When 게이트를 실행, Then `ServicePreconditionTest`는 petclinic 1건만 실행한다.
  - Given 대상을 추가하거나 제외한 설정, When 다시 실행, Then Java를 고치지 않아도 실행 대상이 그 설정을 따른다.
- 검증 레벨: E2E black-box(게이트 실행) + unit(`HarnessConfigTest`)

### REQ-018 — 구문 오류는 YAML 경로를 담은 오류로 즉시 실패한다
- 유형: Functional / 우선순위: Must
- 설명: 알 수 없는 키, 필수 필드 누락, primitive 자리의 null, `version`≠1은 모두 오류다. 기본값으로 메우지 않는다.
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
  - KAFKA에 `directWiring` 요청
- 수용기준:
  - Given 각 오류를 담은 설정, When 로드, Then 오류 종류와 YAML 경로가 담긴 예외가 난다.
- 검증 레벨: unit

### REQ-020 — 치환 문법이 규칙대로 동작한다
- 유형: Functional / 우선순위: Must
- 설명: 치환 문법은 세 가지다. `${env:NAME[:-default]}`(허용 필드: `source.dir`, `env.*` 값), `${chaos.<var>}`(허용 필드: command argv), `$${`(이스케이프). 그 밖의 중괄호는 문자 그대로 둔다.
- 수용기준:
  - Given 설계 문서의 `docker-pause` 예시(`{{.State.Paused}}` 포함), When 로드, Then 성공하고 argv에 `{{.State.Paused}}`가 그대로 남는다.
  - Given 미정의 `${chaos.foo}`, When 로드, Then 오류가 난다.
  - Given argv에 쓴 `${env:X}`, When 로드, Then 허용되지 않은 필드라는 오류가 난다.
  - Given `$${chaos.x}`, When 로드, Then 문자열 `${chaos.x}`가 된다.
  - Given 환경변수가 없고 `${env:P:-../x}`, When 로드, Then `../x`가 된다.
- 검증 레벨: unit

### REQ-021 — 설정이 잘못되면 모든 실행 태스크가 실패하고 리포트는 바뀌지 않는다
- 유형: Functional / 우선순위: Must
- 설명: 설정 검증은 테스트 밖 `validateChaosConfig` 태스크가 한다. `test`·`chaosReport`·`buildImages`가 모두 이 태스크에 의존한다.
- 수용기준:
  - Given 알 수 없는 키가 있는 설정, When `./gradlew chaosReport -Pchaos.config=<그 파일>`, Then non-zero로 끝나고 `docs/reports/gap-cells.json`과 `docs/resilience-gap-report.md`의 내용이 실행 전과 바이트 단위로 같다.
  - 같은 설정으로 `./gradlew test`를 실행하면 non-zero로 끝난다.
- 검증 레벨: E2E black-box(Gradle 실행, `BuildTaskTest` 확장 또는 TestKit)

### REQ-022 — 루트 설정이 기준선의 실행 범위를 재현한다
- 유형: Functional / 우선순위: Must
- 설명: 루트 설정의 runs로 실행했을 때 산출 셀 키 집합(도메인·서비스·시나리오)이 기준선 74셀 키 집합을 포함해야 한다. 추가 셀은 명시한 것(S1b, docker-pause, direct 배선)뿐이어야 한다.
- 수용기준:
  - Given 루트 설정, When 실행 계획(RunPlanner)을 산출, Then 계획된 셀 키 = 기준선 74키 ∪ 명시 추가 키이고, 그 밖의 키는 0개다.
- 검증 레벨: unit(`RunPlannerTest`, 실제 루트 설정 파일 사용)

### REQ-023 — K1/K2는 `kafkaChain`을 가진 대상에서만 돌고, 없으면 명시적으로 skip한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 공개 설정(analytics 없음), When 리포트 실행, Then K1/K2는 skip되고, 콘솔과 리포트 메타에 "kafkaChain 대상 없음으로 K1/K2 생략"이 남는다.
  - Given 루트 설정, When 실행 계획 산출, Then K1/K2가 analytics에 계획된다.
- 검증 레벨: unit + E2E(공개 설정 리포트 실행)

### B. 주입기 SPI (G2)

### REQ-024 — Toxiproxy 주입기가 6종 장애를 PG·MySQL 양쪽에서 정확히 주입하고 원복한다
- 유형: Functional / 우선순위: Must
- 설명: 6종은 `DOWN_REFUSE`, `DOWN_BLACKHOLE`, `LATENCY`, `RESET`, `TIMEOUT`, `BANDWIDTH`다. 스택은 인프라 전용(`infraOnly`)이다.
- 수용기준:
  - Given `infraOnly(POSTGRES)`·`infraOnly(MYSQL)`, When 각 종류를 주입, Then 프로브가 FaultKind별 기대 증상을 보인다:
    - `DOWN_REFUSE`: 즉시 예외
    - `DOWN_BLACKHOLE`·`TIMEOUT`: 타임아웃 예외
    - `LATENCY`: 지연 실측
    - `RESET`: 리셋 예외
    - `BANDWIDTH`: 대용량 전송 지연
  - And 원복 후 30초 안에 정상 쿼리가 성공한다.
  - And 같은 주입·원복을 2회 반복해도 결과가 같다.
- 검증 레벨: E2E black-box(`HarnessSelfTest[toxiproxy × PG/MYSQL]`)

### REQ-025 — command 주입기가 `DOWN_BLACKHOLE`를 주입·검증·원복한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `docker-pause` 주입기와 `infraOnly` 스택, When `DOWN_BLACKHOLE`를 주입, Then `verifyActive()`=ACTIVE이고 프로브는 타임아웃 예외를 낸다.
  - When 핸들을 close, Then `verifyClean(DB)`=INACTIVE이고 30초 안에 정상 쿼리가 성공한다.
- 검증 레벨: E2E black-box(`HarnessSelfTest[docker-pause]`)

### REQ-026 — 주입기는 미지원 장애에 `UnsupportedFaultException`을 낸다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `docker-pause`(LATENCY가 `unsupported`), When LATENCY를 주입, Then `UnsupportedFaultException`이 나고 컨테이너 상태는 바뀌지 않는다.
  - And `supported(DB)`는 {`DOWN_BLACKHOLE`}을 돌려준다.
- 검증 레벨: E2E black-box(self-test)

### REQ-027 — 연결 거부와 블랙홀은 서로 다른 시나리오로 기록된다
- 유형: Functional / 우선순위: Must
- 설명: S1은 `DOWN_REFUSE`, S1b는 `DOWN_BLACKHOLE`이다. 같은 이름의 시나리오가 주입기마다 다른 장애 의미를 갖지 않는다.
- 수용기준:
  - Given petclinic × {toxiproxy, docker-pause}, When 리포트 실행, Then toxiproxy는 S1·S1b 셀을 모두 갖는다.
  - And docker-pause는 S1이 `N/S`이고 S1b는 판정 셀(pass 또는 red)이다.
- 검증 레벨: E2E black-box(리포트 실행 + `verifyReport`)

### REQ-028 — 판정식은 주입기와 무관하다
- 유형: Non-functional / 우선순위: Must
- 설명: 같은 시나리오의 minMet/idealMet 판정은 주입기와 무관한 단일 코드 경로로 계산된다.
- 수용기준:
  - Given 같은 `HttpProbe.Result`를 내는 두 테스트 주입기, When 같은 시나리오를 실행, Then 두 셀의 verdict·minMet·idealMet이 같다.
  - And 리포트 실행에서 petclinic S1b의 toxiproxy 셀과 docker-pause 셀의 근거 형식(상태 코드·소요 ms)이 같다.
- 검증 레벨: unit(`ScenarioJudgeTest`) + E2E

### REQ-029 — 주입기가 스택 구성에 기여할 수 있다(`customize`/`onStackStarted`)
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 테스트 주입기 `SidecarProbeInjector`, When 스택을 기동, Then 사이드카 컨테이너에 `test-run` 라벨이 붙어 있고, 서비스 컨테이너 env에 주입기가 지정한 값이 있으며, `onStackStarted`가 받은 `containerId("service")`가 실제 서비스 컨테이너 ID와 같다.
  - When 스택을 close, Then 사이드카도 남지 않는다.
- 검증 레벨: E2E black-box

### REQ-030 — DB·REDIS는 direct 배선을 선택할 수 있다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `directWiring(DB)`를 요청하는 docker-pause 실행, When 리포트 실행, Then 해당 셀의 `wiring`=`direct`이고, 서비스의 `SPRING_DATASOURCE_URL` 호스트가 `db`(프록시 아님)다.
  - Given KAFKA direct 요청, Then 설정 로드 시 오류가 난다(REQ-019).
- 검증 레벨: E2E black-box

### REQ-031 — command 주입기는 명령을 쉘 없이 argv로 실행하고 프로세스 수명을 관리한다
- 유형: Non-functional / 우선순위: Must
- 설명: 쉘을 거치지 않고 argv로 실행한다. 출력은 파일로 리다이렉트한다. 타임아웃(기본 30초) 시 자식 프로세스까지 강제 종료한다. recover가 실패하면 1회 재시도한 뒤 `RestoreFailedException`을 낸다.
- 수용기준:
  - Given `sleep 120` inject와 timeoutSeconds=2, When 주입, Then 3초 안에 예외가 나고 해당 프로세스와 자식 프로세스가 남지 않는다.
  - Given argv 원소 `a;touch /tmp/x`, When 실행, Then 파일이 생기지 않는다(쉘 해석 없음).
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
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given toxiproxy 리포트 실행, When 각 시나리오가 끝난 직후(스택 생존 중), Then `verifyClean`=INACTIVE(toxic 0개, 프록시 enabled)가 저널에 기록된다.
- 검증 레벨: E2E black-box(저널 원자료 검사)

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
  - Given 리포트 실행, When `build/chaos/<runId>/cells.jsonl`을 확인, Then 모든 셀에 위 필드가 비어 있지 않다(이관된 기준선 셀의 `imageId`는 `unknown` 허용).
- 검증 레벨: E2E black-box

### REQ-039 — 병합 저장소와 렌더링은 왕복해도 정보를 잃지 않는다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 셀 저장소, When 저장 → 로드 → 저장, Then 두 JSON이 같다.
  - Given 같은 키의 새 셀, When 병합, Then 새 셀이 이긴다.
  - Given 현재 설정에 없는 대상의 셀, When 렌더링, Then 표에서 빠지고 "숨긴 셀 n개(설정 외 대상)"의 n이 정확하다.
  - And Markdown은 저장소에서만 생성되고 다시 파싱되지 않는다.
- 검증 레벨: unit

### REQ-040 — 기준선 74셀이 손실 없이 이관된다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `docs/reports/2026-08-10-baseline.md`, When 이관기를 실행, Then 저장소에 74셀이 생기고 red 12개가 보존된다.
  - And injector가 다음과 같이 채워진다: S6은 `jdbc-side`, INSTANCE는 `docker-api`, 나머지는 `toxiproxy`.
  - And `N/A:` 근거가 있는 S6 셀 3개는 verdict=`NA`가 된다.
  - And 출처는 `runId=baseline-2026-08-10`, `harnessSha=f2e996b`다.
- 검증 레벨: unit(실제 기준선 파일 사용)

### REQ-041 — 기준선 대비 변화가 셀 단위로 분류된다
- 유형: Functional / 우선순위: Must
- 설명: 분류는 `유지(red→red)`, `유지(pass→pass)`, `신규 red`, `해소(red→pass)`, `신규 셀`, `사라진 셀`이다.
- 수용기준:
  - Given 각 분류를 하나씩 일으키는 기준선·현재 픽스처, When 렌더링, Then 변화 절의 각 셀 분류가 기대와 같다.
  - And 변화 절은 렌더링마다 다시 생성되고 저장소에 섞이지 않는다.
- 검증 레벨: unit

### REQ-042 — 주입기 저널: 원자료는 실행마다, 커밋 요약은 리포트 실행에서만 갱신된다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 게이트 실행, When 끝남, Then `build/chaos/<runId>/journal.jsonl`에 `source=selftest` 행이 있다.
  - And `docs/injector-journal/**`는 바뀌지 않는다.
  - Given 리포트 실행, Then `docs/injector-journal/<injector>.md`가 다시 생성되며, 다음을 담는다: InjectionPoint, FaultKind별 건수, 주입·복구 소요 p50/p95, 실패·INVALID 건수.
- 검증 레벨: E2E black-box + unit(요약 집계)

### REQ-043 — 최신 이미지로 루트 설정 리포트를 재실행해 리포트를 갱신한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 모든 대상 이미지를 `buildImages`로 다시 빌드(strict 노후 0), When 루트 설정으로 리포트 실행, Then `docs/resilience-gap-report.md`가 이번 runId 셀과 기준선 대비 변화 절을 담아 갱신된다.
  - And `해소` 셀이 있으면 원인 조사 결과가 리포트 하단 메모에 기록된다.
- 검증 레벨: E2E black-box(실행 결과물 확인)

### E. 이미지 빌드·노후 (G5)

### REQ-044 — `buildImages`는 설정 하나를 근거로 빌드하고, 부분 실패를 보고한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 공개 설정, When `./gradlew buildImages`, Then `chaos-petclinic:local`이 jar 선빌드 → `app.jar` 복사 → 하니스 Dockerfile 순서로 빌드된다.
  - Given 존재하지 않는 `source.dir`를 가진 대상이 섞인 설정, When 실행, Then 다른 대상은 빌드되고, 실패 목록을 출력하며 non-zero로 끝난다.
  - And `scripts/build-images.sh`는 같은 결과를 내는 래퍼로 동작한다.
- 검증 레벨: E2E black-box

### REQ-045 — 빌드한 이미지에 출처 라벨이 붙는다
- 유형: Functional / 우선순위: Must
- 설명: 라벨은 `org.opencontainers.image.revision`, `chaos.dirty`, `chaos.ref`, `chaos.dockerfile.sha`(하니스 Dockerfile 사용 시)다.
- 수용기준:
  - Given `buildImages` 완료, When `docker inspect`, Then 라벨 값이 소스 HEAD·작업트리 상태·브랜치·Dockerfile 해시와 같다.
- 검증 레벨: E2E black-box

### REQ-046 — 노후 이미지를 감지하고, strict 모드에서는 실패한다
- 유형: Functional / 우선순위: Must
- 설명: 노후 조건은 5가지다: 라벨 없음, SHA≠HEAD(또는 `source.ref`), `chaos.dirty=true`, 현재 작업트리 dirty, Dockerfile 해시 불일치.
- 수용기준:
  - Given 각 조건을 만든 테스트 이미지, When `ImageFreshness` 점검, Then 해당 조건이 사유로 보고된다.
  - And 기본은 경고이고 `-Pchaos.strictImages=true`면 `ServicePreconditionTest`가 실패한다.
  - And 테스트 이미지는 끝난 뒤 남지 않는다.
  - Given `source.dir` 미지정, Then "점검 생략" 로그가 남는다.
- 검증 레벨: integration(`ImageFreshnessTest`)

### F. 게이트·CI (G4)

### REQ-047 — 공개 설정만으로 게이트가 green이다(비공개 이미지 불필요)
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given petclinic 소스와 하니스만 있는 환경(tainted 이미지 없음), When `./gradlew buildImages test -Pchaos.config=config/ci-public.yaml`, Then BUILD SUCCESSFUL이다.
  - And self-test는 `infraOnly` 스택만 쓴다(tainted 이미지 참조 0).
- 검증 레벨: E2E black-box(로컬 + CI)

### REQ-048 — 게이트가 기대 테스트 클래스를 모두 실행했는지 검증한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given 게이트 완료, When `verifyGateCoverage`, Then 기대 목록의 모든 클래스가 JUnit XML에서 실행 1건 이상이다.
  - Given 기대 목록의 클래스 하나에서 태그를 뺀 상태, Then 이 태스크가 실패한다.
- 검증 레벨: integration(Gradle 실행)

### REQ-049 — 스택 종료 후 `test-run` 컨테이너·이미지 잔존이 0이다
- 유형: Non-functional / 우선순위: Must
- 수용기준:
  - Given 게이트 또는 리포트 실행 완료, When `docker ps -a --filter label=test-run`과 `docker images --filter label=test-run`, Then 둘 다 0건이다.
- 검증 레벨: E2E black-box(`LeakGateTest` 확장 + CI 단계)

### REQ-050 — CI가 게이트를 실제로 실행한다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `gate.yml`(트리거: main push, PR, 수동), When 실행, Then 단계가 다음 순서로 수행되고 job이 green이다: JDK 21 → 하니스와 fork petclinic을 sibling 경로로 체크아웃 → `buildImages test`(공개 설정, strict) → `verifyGateCoverage` → 누수 0 확인.
- 검증 레벨: E2E(CI 실행 기록)

### REQ-051 — tainted 게이트는 시크릿이 있을 때만 돌고, 없으면 건너뛴 사실을 남긴다
- 유형: Functional / 우선순위: Must
- 수용기준:
  - Given `TAINTED_READ_TOKEN` 없음, When `gate.yml` 실행, Then tainted job이 skip되고 job summary에 "tainted 게이트 건너뜀: 시크릿 없음"이 남는다.
  - Given 시크릿 있음, Then tainted 5개를 체크아웃하고 루트 설정으로 게이트를 실행한다.
- 검증 레벨: E2E(CI 실행 기록. 시크릿 있는 경로는 사용자가 시크릿을 등록한 경우에만 확인 가능)

### REQ-052 — 리포트 실행 CI job은 수동이며 산출물을 artifact로 남긴다
- 유형: Functional / 우선순위: Should
- 수용기준:
  - Given `workflow_dispatch`로 chaosReport job 실행, When 끝남, Then `build/chaos/**`와 렌더링된 리포트가 artifact로 업로드된다.
- 검증 레벨: E2E(CI 실행 기록)

### REQ-053 — SonarQube 워크플로가 JDK 21을 쓴다
- 유형: Non-functional / 우선순위: Should
- 수용기준:
  - Given `sonar.yml`, When 실행, Then `setup-java`가 21이고 빌드 단계가 툴체인 불일치 없이 성공한다.
- 검증 레벨: E2E(CI 실행 기록)

### REQ-054 — self-test는 장애가 어떤 형태여도 유한 시간 안에 끝난다
- 유형: Non-functional / 우선순위: Must
- 수용기준:
  - Given 블랙홀·타임아웃 장애, When self-test 실행, Then 각 테스트가 30초 안에 끝난다(`assertTimeoutPreemptively`).
  - And `probeConnection()`에 connect/socket 타임아웃이 설정되어 있다.
- 검증 레벨: E2E black-box

### G. 문서 (G8, G9)

### REQ-055 — 문서가 참조하는 Gradle 태스크·테스트가 실재한다
- 유형: Functional / 우선순위: Must
- 설명: 스캔 범위는 README, `db-chaos-guide.md`, 최신 요구사항명세의 매트릭스다. 제외 대상은 specs/plans 하위, 자동 생성물, `doc-drift:ignore` 표시 줄이다.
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
  - Given 이 프로젝트 맥락이 없는 서브에이전트와 빈 디렉터리, When README의 Quickstart만 따라 수행, Then 게이트가 green이고 리포트 파일에 petclinic 셀이 생성된다.
  - And 수행 기록과 반영한 README 수정이 `docs/onboarding-check-2026-11.md`에 남는다.
- 검증 레벨: 수동 E2E

### REQ-058 — README가 command 주입기의 신뢰 경계를 명시한다
- 유형: Non-functional / 우선순위: Should
- 수용기준:
  - Given README, Then "설정 파일이 임의 명령을 실행하므로 신뢰 경계 안에서만 사용한다"는 내용과 argv·치환 화이트리스트 규칙이 있다.
- 검증 레벨: 리뷰(`DocDriftTest`에 문자열 존재 검사 포함)

## 기존 REQ 개정 (2026-07-20 명세)
아래 기존 REQ는 수용 테스트가 바뀐다. 2026-07-20 명세 매트릭스에 "개정 → 2026-11-30 명세" 표시를 하고, 새 테스트를 가리키게 고친다. 이 REQ들도 완료 정의에 포함된다.

| 기존 REQ | 변경 | 새 수용 테스트 |
|---|---|---|
| REQ-001 | "6서비스" → 설정의 대상 전부 | `ServicePreconditionTest#stack_starts_and_baseline_ok`(설정 기반) |
| REQ-002/003/004/009 | 대상이 `infraOnly(PG/MYSQL)` × 주입기로 바뀜 | `HarnessSelfTest`(파라미터화) — REQ-024와 공유 |
| REQ-005 | 비공개 COMMUNITY → `infraOnly(MYSQL)` | `SqlFaultsSelfTest#mysqlSqlFaults`, `#pgSqlFaults` |
| REQ-006a~e | `Faults` → SPI 경유 | `DbFaultScenarioTest#scenarios` |
| REQ-006f | S6 비적용 셀 → `N/A` | `DbFaultScenarioTest#scenarios` + REQ-033 |
| REQ-007 | `N/S`/`N/A`/`INVALID` 분리 추가 | REQ-032~035 테스트 |
| REQ-008 | 병합 저장소 + 렌더링 | REQ-037~041 테스트 |
| REQ-010 | 옛 태스크명 → `chaosReport`, `Unit` 태그 | `BuildTaskTest#tagContract`(Unit 포함) <!-- doc-drift:ignore --> |
| REQ-012 | 스크립트 → `buildImages` | REQ-044 |
| REQ-013 | 컨테이너 + 이미지 잔존 | `LeakGateTest#noResidualContainers` + REQ-049 |
| REQ-014~016 | SPI 경유(Kafka/Redis/INSTANCE) | `KafkaFaultScenarioTest`, `KafkaChainScenarioTest`, `RedisFaultScenarioTest`, `InstanceFaultScenarioTest` |

## 추적 매트릭스
| REQ-ID | 요구사항 | 수용 테스트 | Level | Status |
|--------|----------|-------------|-------|--------|
| REQ-017 | YAML 대상만 실행 | `HarnessConfigTest#loadsOnlyConfiguredTargets`, `ServicePreconditionTest`(공개 설정) | E2E+unit | 🔴 planned |
| REQ-018 | 구문 오류 즉시 실패 | `HarnessConfigTest#syntaxErrorsReportYamlPath` | unit | 🔴 planned |
| REQ-019 | 의미 오류 실패 | `HarnessConfigTest#semanticErrorsReportYamlPath` | unit | 🔴 planned |
| REQ-020 | 치환 문법 | `HarnessConfigTest#substitutionRules` | unit | 🔴 planned |
| REQ-021 | 설정 오류 시 태스크 실패·리포트 불변 | `BuildTaskTest#invalidConfigFailsAllTasksAndKeepsReport` | E2E | 🔴 planned |
| REQ-022 | 기준선 실행 범위 재현 | `RunPlannerTest#rootConfigReproducesBaselineScope` | unit | 🔴 planned |
| REQ-023 | K1/K2 skip 명시 | `RunPlannerTest#kafkaChainOnlyForConfiguredTargets`, 공개 설정 리포트 메타 | unit+E2E | 🔴 planned |
| REQ-024 | Toxiproxy 6종 × PG/MySQL | `HarnessSelfTest#faultSymptoms[toxiproxy]` | E2E | 🔴 planned |
| REQ-025 | command DOWN_BLACKHOLE | `HarnessSelfTest#faultSymptoms[docker-pause]` | E2E | 🔴 planned |
| REQ-026 | 미지원 → 예외 | `HarnessSelfTest#unsupportedFaultThrows` | E2E | 🔴 planned |
| REQ-027 | 거부/블랙홀 분리 | `ReportVerifierTest#s1AndS1bDistinct`, `verifyReport` | E2E | 🔴 planned |
| REQ-028 | 판정식 주입기 무관 | `ScenarioJudgeTest#sameProbeSameVerdictAcrossInjectors` | unit+E2E | 🔴 planned |
| REQ-029 | customize 확장점 | `InjectorExtensionSelfTest#sidecarCustomization` | E2E | 🔴 planned |
| REQ-030 | direct 배선 | `InjectorExtensionSelfTest#directWiringDb` | E2E | 🔴 planned |
| REQ-031 | command 프로세스 관리 | `CommandInjectorTest#{timeoutKillsDescendants, noShellInterpretation, recoverRetriedOnce, largeOutputNoDeadlock}` | unit | 🔴 planned |
| REQ-032 | N/S 셀 | `ScenarioRunnerTest#unsupportedRecordsNs` | unit | 🔴 planned |
| REQ-033 | N/A 셀 | `ScenarioRunnerTest#notApplicableRecordsNa` | unit | 🔴 planned |
| REQ-034 | 주입 실패 INVALID | `ScenarioRunnerTest#injectionInactiveRecordsInvalid` | unit | 🔴 planned |
| REQ-035 | 원복 실패 처리 | `ScenarioRunnerTest#restoreFailureKeepsMeasuredAndInvalidatesRest` | unit | 🔴 planned |
| REQ-036 | 경계 원복 확인 | `JournalVerifierTest#verifyCleanRecordedPerScenario` | E2E | 🔴 planned |
| REQ-037 | verdict 명시·합계 | `GapReportTest#verdictStoredAndTotalsPerVerdict` | unit | 🔴 planned |
| REQ-038 | 셀 출처 메타 | `ReportVerifierTest#cellsHaveProvenance` | E2E | 🔴 planned |
| REQ-039 | 저장소 왕복·숨김 | `GapReportTest#roundTripAndHiddenCount` | unit | 🔴 planned |
| REQ-040 | 기준선 이관 | `BaselineMigrationTest#migrates74CellsWith12Red` | unit | 🔴 planned |
| REQ-041 | 변화 분류 | `GapReportTest#changeClassification` | unit | 🔴 planned |
| REQ-042 | 저널 원자료·요약 | `JournalTest#gateDoesNotTouchDocs`, `JournalTest#summaryAggregates` | E2E+unit | 🔴 planned |
| REQ-043 | 최신 이미지 재실행 | 실행 결과물(`docs/resilience-gap-report.md` runId·변화 절) | E2E | 🔴 planned |
| REQ-044 | buildImages 단일 근거·부분 실패 | `BuildTaskTest#buildImagesPartialFailure` | E2E | 🔴 planned |
| REQ-045 | 이미지 라벨 | `ImageFreshnessTest#builtImageHasLabels` | E2E | 🔴 planned |
| REQ-046 | 노후 감지·strict | `ImageFreshnessTest#detectsFiveStaleConditions` | integration | 🔴 planned |
| REQ-047 | 공개 설정 게이트 green | 게이트 실행(공개 설정) | E2E | 🔴 planned |
| REQ-048 | 게이트 실행 커버리지 | `BuildTaskTest#verifyGateCoverageFailsOnMissingClass` | integration | 🔴 planned |
| REQ-049 | 컨테이너·이미지 잔존 0 | `LeakGateTest#noResidualContainers`(확장), CI 누수 단계 | E2E | 🔴 planned |
| REQ-050 | CI 게이트 실행 | `gate.yml` 실행 기록 | E2E | 🔴 planned |
| REQ-051 | tainted job 분기 | `gate.yml` 실행 기록(시크릿 없음 경로) | E2E | 🔴 planned |
| REQ-052 | chaosReport 수동 job | `gate.yml` workflow_dispatch 실행 기록 | E2E | 🔴 planned |
| REQ-053 | Sonar JDK 21 | `sonar.yml` 실행 기록 | E2E | 🔴 planned |
| REQ-054 | self-test 유한 시간 | `HarnessSelfTest`(preemptive timeout) | E2E | 🔴 planned |
| REQ-055 | 문서 참조 실재 | `DocDriftTest#referencesExist`, `DocDriftTest#detectsMissingTask` | unit | 🔴 planned |
| REQ-056 | 드리프트 정정 | `DocDriftTest` + 리뷰 | unit | 🔴 planned |
| REQ-057 | 외부인 quickstart | `docs/onboarding-check-2026-11.md` | 수동 E2E | 🔴 planned |
| REQ-058 | 신뢰 경계 명시 | `DocDriftTest#readmeStatesTrustBoundary` | unit | 🔴 planned |

Coverage: 0/42 green (0%) — target 100% (대상: Must 39 + 미연기 Should 3). 제외 0. 개정 기존 REQ(001~016)는 별도로 green 유지 필수.

## 비고
- REQ-051의 "시크릿 있음" 경로는 사용자가 저장소에 `TAINTED_READ_TOKEN`을 등록해야 확인할 수 있다. 등록되지 않은 상태에서는 "시크릿 없음" 경로만 green으로 판정하고, 그 사실을 매트릭스 비고에 남긴다.
- 설계 문서 6장의 E# ↔ REQ 후보 번호는 이 명세의 번호로 대체한다(E1→REQ-017~021, E2→REQ-047·048, E3→REQ-024, E4→REQ-025·026, E5→REQ-032~035, E6→REQ-027·028, E7→REQ-037·039·040, E8→REQ-045·046, E9→REQ-041, E10→REQ-055, E11→REQ-036·049, E12→REQ-029·030, E13→REQ-057, E14→REQ-044).
