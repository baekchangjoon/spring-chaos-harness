# spring-db-chaos-tests 요구사항명세

> 출처(design spec): docs/superpowers/specs/2026-07-20-spring-db-chaos-tests-design.md
> 완료 정의(DoD): 커버리지 대상 요구사항(Must + 미연기 Should)이 모두 ≥1개의 통과 수용 테스트를 가짐 (대상 매트릭스 전부 green)

## 프레이밍(중요)

이 하니스의 목적은 대상 서비스의 **복원력 격차를 드러내는 것**이다. 따라서:

- **커버리지(green) 대상 = 하니스 자체의 능력**: 정상상태 확립, 장애 주입·복구 감지 정확성, 시나리오 완주, 결정성, 리포트 산출, 게이트 분리.
- **대상 서비스의 복원력 pass/red 자체는 요구사항이 아니라 산출물(리포트 데이터)** 이다. 특정 서비스가 S1에서 red인 것은 "요구 미충족"이 아니라 "발견"이다. → REQ로 두지 않고 `🔵 out-of-scope`(리포트 내용)로 분리한다.
- 즉 "S3 시나리오가 verdict를 산출하며 완주하는가"는 Must(REQ-006)지만, "auth-user가 S3에서 green인가"는 커버리지 분모에 넣지 않는다.

## 요구사항 목록

### REQ-001 — 서비스 스택 기동 및 정상상태 확립
- 유형: Functional
- 우선순위: Must
- 설명: 각 대상 서비스(petclinic, auth-user, community, analytics, mindgraph, diary)에 대해 DB + Toxiproxy + 보조 의존성(Redis/Kafka/diary, 모두 healthy) + 서비스 컨테이너를 기동하고, 장애 주입 전 baseline(정상상태)을 확립한다.
- 수용기준:
  - Given 대상 서비스의 ChaosTarget 정의, When ChaosStack이 스택을 기동하면, Then 서비스 `/actuator/health`가 UP이고 read 엔드포인트가 2xx를 반환한다.
  - Given 보조 의존성이 필요한 서비스(community·analytics·mindgraph·diary=Kafka, auth-user·mindgraph=Redis, mindgraph=diary), When 스택을 기동하면, Then Kafka 미제공으로 인한 health DOWN 없이 UP에 도달한다.
- 검증 레벨: E2E black-box (precondition)

### REQ-002 — DB 트래픽 Toxiproxy 우회 배선
- 유형: Functional
- 우선순위: Must
- 설명: 서비스의 JDBC DB 연결이 Toxiproxy 프록시를 경유하도록 `SPRING_DATASOURCE_URL/USERNAME/PASSWORD` env 오버라이드로 배선한다(docker 프로파일의 하드코딩 호스트를 우회).
- 수용기준:
  - Given docker 프로파일이 DB 호스트를 하드코딩한 서비스, When 서비스 컨테이너를 env 오버라이드로 기동하면, Then 서비스는 Toxiproxy 프록시 엔드포인트를 통해 DB에 연결되어 정상상태를 확립한다(REQ-001 성립이 우회 성공의 관측 증거).
- 검증 레벨: E2E black-box (HarnessSelfTest)

### REQ-003 — 네트워크 장애 주입 정확성
- 유형: Functional
- 우선순위: Must
- 설명: `Faults`의 네트워크 토식(dbDown, dbLatency, dbResetPeer, dbTimeout, dbBandwidthLimit)이 실제로 DB 접근 경로에 해당 장애를 유발한다.
- 수용기준:
  - Given healthy 스택, When `dbDown()`을 주입하면, Then Toxiproxy를 경유하는 신규 DB 연결이 실제로 실패한다(하니스의 직접 프로브 커넥션으로 확인).
  - Given healthy 스택, When `dbLatency(N ms)`를 주입하면, Then 프로브 쿼리 왕복이 최소 N ms 이상 지연된다.
- 검증 레벨: E2E black-box (HarnessSelfTest)

### REQ-004 — 복구 감지 정확성
- 유형: Functional
- 우선순위: Must
- 설명: `dbRecover()`(proxy 재활성) 후 DB 접근이 정상으로 복귀함을 하니스가 감지한다.
- 수용기준:
  - Given dbDown이 주입된 스택, When `dbRecover()`를 호출하면, Then 하니스 프로브 커넥션이 유한 시간(Awaitility 타임아웃) 내 다시 성공한다.
- 검증 레벨: E2E black-box (HarnessSelfTest)

### REQ-005 — SQL-native 병리 주입(엔진별)
- 유형: Functional
- 우선순위: Must
- 설명: side JDBC 커넥션으로 DB 엔진별 SQL 병리를 결정적으로 주입한다 — PostgreSQL: 행 락/데드락/temp-file, MySQL: 행 락/데드락.
- 수용기준:
  - Given PG 대상 스택, When `PgSqlFaults.holdRowLock(table,id)`로 락을 보유하면, Then 하니스 프로브의 동일 행 `SELECT … FOR UPDATE`가 락 해제 전까지 블록됨을 확인한다.
  - Given MySQL 대상 스택, When `MySqlFaults`로 2트랜잭션 데드락을 유발하면, Then 한 트랜잭션이 deadlock 에러로 종료됨을 확인한다.
  - Given MySQL 대상, When temp-file 병리 API를 조회하면, Then 미지원(PG 전용)임이 계약으로 드러난다(오호출 방지).
- 검증 레벨: E2E black-box (HarnessSelfTest)

### REQ-006 — 시나리오 완주 및 verdict 산출
- 유형: Functional
- 우선순위: Must
- 설명: 각 대상 서비스의 **적용 가능한** S1~S6 시나리오가 "정상상태 확립 → 장애 주입 → 대응 assert → 복구 → 복귀 assert" 골격을 완주하고, pass/red **verdict를 산출**한다. (red는 실패가 아니라 발견 — REQ 충족은 "완주+verdict 산출"이다.)
- 수용기준:
  - Given 정상상태가 확립된 서비스 스택, When 적용 가능한 시나리오를 실행하면, Then 시나리오는 무한 hang 없이 유한 시간 내 종료하고 pass 또는 red verdict를 기록한다.
  - Given 시나리오의 대응 assert가 실패(red), When 리포트를 집계하면, Then 그 red는 "격차 발견"으로 분류되고 하니스 실패로 처리되지 않는다.
- 검증 레벨: E2E black-box (DbChaos, 실행 완주 관점에서 검증)

### REQ-007 — 정상상태 실패와 격차 red의 판정 분리
- 유형: Functional
- 우선순위: Must
- 설명: "정상상태 확립 단계"의 실패(배선 버그: 잘못된 엔드포인트·스키마·컨테이너 미기동)와 "장애 대응 assert 단계"의 실패(진짜 격차)를 구분한다.
- 수용기준:
  - Given 정상상태 확립 단계가 실패하는 상황, When 시나리오를 실행하면, Then JUnit Assumption 실패(또는 `@Tag("Precondition")` 하드 실패)로 분리되어 복원력 격차 리포트 집계에서 **제외**된다.
  - Given 정상상태는 확립되고 대응 assert만 실패, When 리포트를 집계하면, Then 격차(finding)로 집계된다.
- 검증 레벨: E2E black-box (구조/HarnessSelfTest)

### REQ-008 — 복원력 격차 리포트 산출
- 유형: Functional
- 우선순위: Must
- 설명: 서비스 × 시나리오의 pass/red를 `docs/resilience-gap-report.md`로 산출한다(각 셀은 최소합격/이상 신호 기준과 함께).
- 수용기준:
  - Given DbChaos 실행이 완료됨, When 리포트 산출을 수행하면, Then 서비스×적용시나리오 매트릭스가 pass/red로 채워진 Markdown 리포트가 생성된다.
- 검증 레벨: integration (리포트 생성 로직)

### REQ-009 — 결정성(재현성)
- 유형: Non-functional
- 우선순위: Must
- 설명: 동일 커밋에서 반복 실행 시 각 시나리오 verdict가 재현된다. 재현 불가 시나리오는 `@Tag("Quarantine")`로 격리한다.
- 수용기준:
  - Given 동일 커밋, When self-test/시나리오를 연속 2회 실행하면, Then 비-quarantine 시나리오의 pass/red 판정이 동일하다.
- 검증 레벨: E2E black-box (반복 실행)

### REQ-010 — CI 게이트와 리포트 실행의 분리
- 유형: Non-functional
- 우선순위: Must
- 설명: 기본 `test` 태스크는 게이트 대상(HarnessSelfTest + Precondition)만 실행하고, red-by-design인 DbChaos는 별도 non-gating Gradle task로 실행한다.
- 수용기준:
  - Given 프로젝트 빌드, When 기본 `./gradlew test`를 실행하면, Then HarnessSelfTest/Precondition 태그만 실행되어 red-by-design 시나리오가 빌드를 실패시키지 않는다.
  - Given 리포트가 필요할 때, When DbChaos 전용 task를 실행하면, Then DbChaos 시나리오가 실행되고 게이트로 취급되지 않는다.
- 검증 레벨: integration (Gradle task 구성)

### REQ-011 — 보강 레퍼런스 문서 산출·업로드
- 유형: Functional
- 우선순위: Should
- 설명: "Spring 서비스 DB 장애 대응 카오스 테스트" 보강 MD 문서(`docs/db-chaos-guide.md`, 한국어)를 작성하고 Google Drive `Markdown/spring-db-chaos-tests/` + Evernote에 업로드한다.
- 수용기준:
  - Given 설계·요구사항이 확정됨, When 보강 문서를 작성하면, Then db-chaos-guide.md가 존재하고 Drive URL + Evernote GUID가 보고된다.
- 검증 레벨: 수동/문서 확인

### REQ-012 — petclinic 이미지 buildpacks 빌드
- 유형: Functional
- 우선순위: Should
- 설명: 앱 Dockerfile이 없는 petclinic을 `./mvnw spring-boot:build-image`(buildpacks)로 소스에서 이미지 빌드해 하니스가 소비한다(1회 빌드 후 캐시).
- 수용기준:
  - Given petclinic 소스, When 하니스가 이미지를 확보하면, Then buildpacks로 빌드된 로컬 이미지 태그로 컨테이너를 기동해 REQ-001을 성립시킨다.
- 검증 레벨: E2E black-box (Precondition, petclinic)

## 추적 매트릭스

| REQ-ID | 요구사항 | 수용 테스트 | Level | Status |
|--------|----------|-------------|-------|--------|
| REQ-001 | 스택 기동·정상상태 확립 | `*DbChaosTest#precondition_*` (서비스별) | E2E | 🔴 planned |
| REQ-002 | DB Toxiproxy 우회 배선 | `HarnessSelfTest#dbTrafficRoutedThroughToxiproxy` | E2E | 🔴 planned |
| REQ-003 | 네트워크 장애 주입 정확성 | `HarnessSelfTest#dbDownBlocksConnections`, `#dbLatencyDelaysProbe` | E2E | 🔴 planned |
| REQ-004 | 복구 감지 정확성 | `HarnessSelfTest#dbRecoverRestoresConnection` | E2E | 🔴 planned |
| REQ-005 | SQL 병리 주입(엔진별) | `HarnessSelfTest#pgRowLockBlocks`, `#mysqlDeadlock`, `#mysqlTempFileUnsupported` | E2E | 🔴 planned |
| REQ-006 | 시나리오 완주·verdict 산출 | `*DbChaosTest#s1..s6_*` (적용 시나리오) | E2E | 🔴 planned |
| REQ-007 | 정상상태 실패 vs 격차 red 분리 | `HarnessSelfTest#preconditionFailureExcludedFromReport` | E2E | 🔴 planned |
| REQ-008 | 격차 리포트 산출 | `GapReportTest#generatesMatrix` | integration | 🔴 planned |
| REQ-009 | 결정성(재현) | `HarnessSelfTest#verdictsReproducibleAcrossRuns` | E2E | 🔴 planned |
| REQ-010 | 게이트/리포트 task 분리 | `BuildTaskTest#defaultTestRunsSelfTestOnly` | integration | 🔴 planned |
| REQ-011 | 보강 문서·업로드 | 수동 확인(문서 존재 + Drive/Evernote) | manual | 🔴 planned |
| REQ-012 | petclinic buildpacks 빌드 | `PetclinicDbChaosTest#precondition_petclinic` | E2E | 🔴 planned |

Coverage: 0/12 green (0%) — target 100% (대상: Must 10개 + 미연기 Should 2개[REQ-011·REQ-012]). 제외: 대상 서비스별 복원력 pass/red 판정은 산출물(🔵 out-of-scope, 리포트 데이터).

## 커버리지 규칙

- 분모 = Must(REQ-001~010) + 미연기 Should(REQ-011·012) = 12.
- 대상 서비스의 개별 복원력 결과(예: "auth-user S1 red")는 요구가 아니라 **REQ-008 리포트의 내용**이므로 분모에서 제외(🔵).
- Won't/Could 없음.

## 자기검토

1. **고아 행위 없음** — design spec의 아키텍처(§4·§5), 장애 카탈로그(§6), assertion 전략(§7), E2E 명세(§8), 결정성(§9), 산출물(§11)이 각각 REQ-001~012로 매핑됨. ✅
2. **원자성** — 장애 주입(REQ-003)과 복구(REQ-004), SQL 병리(REQ-005)를 분리. 시나리오 완주(REQ-006)와 판정 분리(REQ-007)를 분리. ✅
3. **수용기준 완비** — 전 REQ에 Given-When-Then 존재. ✅
4. **커버리지 규칙 명시** — 분모·제외를 Coverage 줄과 규칙 절에 명시. ✅
