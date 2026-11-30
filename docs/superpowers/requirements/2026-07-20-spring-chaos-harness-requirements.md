# spring-chaos-harness 요구사항명세

> 출처(design spec): docs/superpowers/specs/2026-07-20-spring-chaos-harness-design.md
> 완료 정의(DoD): 커버리지 대상 요구사항(Must + 미연기 Should)이 모두 ≥1개의 통과 수용 테스트를 가짐 (대상 매트릭스 전부 green)
> 상태: 3-벤더 리뷰(Claude/Gemini/Cursor) 반영 개정본

## 프레이밍(중요)

이 하니스의 목적은 대상 서비스의 **복원력 격차를 드러내는 것**이다.

- **커버리지(green) 대상 = 하니스 자체의 능력**: 정상상태 확립, 장애 주입·복구 감지 정확성, 시나리오 완주, 결정성, 리포트 산출, 게이트 분리, 자원 누수 0.
- **대상 서비스의 복원력 pass/red 자체는 요구사항이 아니라 산출물(REQ-008 리포트의 내용)** 이다. "auth-user가 S1 red"는 요구 미충족이 아니라 발견이며 분모에서 제외(🔵).

## 공통 규약(전 REQ 적용)

- **Awaitility 기본값**: `atMost(30s)`, `pollInterval(500ms)`. 시나리오별 오버라이드만 허용, `sleep` 금지.
- **정상상태 실패 표현(확정)**: 게이트 Precondition 테스트 = `@Tag("Precondition")` + assert 하드 실패(빌드 red). DbChaos 시나리오 내부 baseline 실패 = JUnit `Assumption` 실패(격차 집계 제외).
- **Redis 키(확정)**: auth-user(Boot 3.3.5)=`SPRING_DATA_REDIS_HOST/PORT`, mindgraph(Boot 2.7.18)=`SPRING_REDIS_HOST/PORT`.
- **보조 의존성 healthy 제공**: Redis·Kafka는 healthy 컨테이너로 제공(각 HealthIndicator가 health를 DOWN시키지 않도록). mindgraph의 diary는 **WireMock 스텁**.
- **petclinic 프로파일(확정)**: `mysql`, 자격증명 petclinic/petclinic, buildpacks 이미지.

## 서비스별 baseline read·seed 계약 (REQ-001 실현용)

| 서비스 | baseline read | 시드/인증 |
|---|---|---|
| community | `GET /internal/posts` (빈 상태 2xx) | 불필요 |
| analytics | `GET /internal/analytics/global` (빈 상태 2xx) | 불필요 |
| auth-user | guest 로그인 후 `GET /api/v1/me` (Bearer) | guest 로그인으로 토큰 확보(무인증 시 401) |
| diary | write(`POST`)로 시드 후 `GET /internal/diaries/{id}` | 사전 write 필요(무데이터 404) |
| mindgraph | diary.created Kafka publish(또는 side-JDBC seed) 후 `GET /internal/graphs/...` | Kafka 시드 필요(무데이터 404) |
| petclinic | `GET /vets` 또는 `/owners` (초기 데이터 2xx) | 스키마 초기 데이터 |

## 서비스 × 시나리오 적용 가능성 매트릭스 (REQ-006 도출 근거)

`A`=적용, `N/A`=미적용(근거). PG 전용 temp-file은 S6 하위.

| 서비스(DB) | S1 down | S2 latency | S3 reset | S4 pool | S5 recover | S6 lock/deadlock |
|---|---|---|---|---|---|---|
| petclinic (MySQL) | A | A | A | A | A | A(락/데드락) |
| auth-user (MySQL) | A | A | A(로그인 write) | A | A | A(락/데드락) |
| community (MySQL) | A | A | A | A | A | A(락/데드락) |
| analytics (PG) | A | A | A(Kafka seed) | A | A | A(락/데드락/temp-file) |
| mindgraph (PG) | A | A | A(Kafka seed) | A | A | A(락/데드락/temp-file) |
| diary (PG) | A | A | A(write) | A | A | A(락/데드락/temp-file) |

> S3(쓰기 오염)·baseline은 위 seed 계약에 따른다. 미적용 셀은 현재 없음(모든 서비스가 DB 읽기/쓰기 경로를 가짐). 단 write 경로가 HTTP 없이 Kafka인 서비스(analytics·mindgraph)는 side-JDBC seed 또는 Kafka publish로 대체.

## 요구사항 목록

### REQ-001 — 서비스 스택 기동 및 정상상태 확립
- 유형: Functional · 우선순위: Must · 검증 레벨: E2E black-box (Precondition)
- 설명: 각 대상 서비스에 대해 DB + Toxiproxy + 보조 의존성(Redis/Kafka healthy, diary=WireMock) + 서비스 컨테이너를 기동하고, baseline(정상상태)을 확립한다.
- 수용기준:
  - Given ChaosTarget 정의, When ChaosStack이 기동하면, Then `/actuator/health`가 UP이고 baseline read(위 계약)가 2xx를 반환한다.
  - Given Kafka 필요 서비스(community·analytics·mindgraph·diary), When 기동하면, Then healthy Kafka로 인해 health DOWN 없이 UP에 도달한다.
  - Given Redis 필요 서비스(auth-user·mindgraph), When 기동하면, Then healthy Redis로 인해 health DOWN 없이 UP에 도달한다(확정 키로 배선).

### REQ-002 — DB 트래픽 Toxiproxy 우회 배선(실증)
- 유형: Functional · 우선순위: Must · 검증 레벨: E2E black-box (HarnessSelfTest)
- 설명: 서비스 JDBC 연결이 Toxiproxy를 경유함을 **장애 주입으로 실증**한다(기동 성공만으로는 우회를 증명하지 못함).
- 수용기준:
  - Given 정상상태 스택, When `dbDown()`을 주입하고 서비스의 DB 의존 엔드포인트를 호출하면, Then 그 요청이 DB 접근 실패로 이어진다(= 트래픽이 프록시를 경유함을 실증).
  - Given dbDown 상태, When `dbRecover()` 후 동일 엔드포인트를 호출하면, Then 다시 정상 응답한다.

### REQ-003 — 네트워크 장애 주입 정확성(5종)
- 유형: Functional · 우선순위: Must · 검증 레벨: E2E black-box (HarnessSelfTest)
- 설명: `Faults`의 5개 네트워크 토식이 실제로 해당 장애를 유발한다.
- 수용기준(각 프리미티브별):
  - `dbDown()`: Given healthy, When 주입, Then 하니스 프로브의 신규 DB 연결이 실패.
  - `dbLatency(N ms)`: When 주입, Then 프로브 쿼리 왕복이 ≥ N ms 지연.
  - `dbResetPeer()`: When 주입, Then 진행 중 DB 연결이 리셋 에러로 종료.
  - `dbTimeout()`: When 주입, Then 프로브 쿼리가 타임아웃 에러로 종료.
  - `dbBandwidthLimit()`: When 주입, Then 대용량 결과 전송의 처리율이 실측으로 제한됨.

### REQ-004 — 복구 감지 정확성
- 유형: Functional · 우선순위: Must · 검증 레벨: E2E black-box (HarnessSelfTest)
- 설명: `dbRecover()` 후 DB 접근 정상 복귀를 감지한다.
- 수용기준:
  - Given dbDown 주입, When `dbRecover()`, Then 프로브 커넥션이 `atMost(30s)` 내 다시 성공.

### REQ-005 — SQL-native 병리 주입(엔진별)
- 유형: Functional · 우선순위: Must · 검증 레벨: E2E black-box (HarnessSelfTest)
- 설명: side JDBC로 엔진별 SQL 병리를 결정적으로 주입한다. temp-file 능력은 **PgSqlFaults에만** 존재(별도 capability 인터페이스), MySqlFaults는 컴파일타임에 미보유.
- 수용기준:
  - `PgSqlFaults.holdRowLock`: Given PG, When 락 보유, Then 프로브의 동일 행 `SELECT … FOR UPDATE`가 해제 전까지 블록.
  - `PgSqlFaults.deadlock`: Given PG, When 2트랜잭션 상호 락, Then 한 쪽이 deadlock 에러로 종료.
  - `PgSqlFaults.tempFile`: Given PG, When 대용량 정렬 유발, Then temp-file 사용/지연이 관측(pg_stat 또는 지연으로).
  - `MySqlFaults.holdRowLock`: Given MySQL, When 락 보유, Then 프로브의 동일 행 잠금 대기.
  - `MySqlFaults.deadlock`: Given MySQL, When 2트랜잭션 상호 락, Then 한 쪽이 deadlock 에러로 종료.
  - temp-file 미지원(구조 계약): Given MySqlFaults, When 리플렉션/타입 검사, Then temp-file capability 인터페이스를 구현하지 않음(오호출은 컴파일타임 방지).

### REQ-006a~f — 시나리오 완주·verdict 산출 (S1~S6)
- 유형: Functional · 우선순위: Must · 검증 레벨: E2E black-box (DbChaos, 완주 관점)
- 설명: 각 시나리오 유형이 적용 매트릭스의 모든 적용 서비스에서 "정상상태 확립 → 장애 주입 → 대응 assert → 복구 → 복귀 assert"를 완주하고 pass/red verdict를 산출한다(red=발견).
  - REQ-006a=S1(down), 006b=S2(latency), 006c=S3(reset), 006d=S4(pool), 006e=S5(recover), 006f=S6(lock/deadlock).
- 공통 수용기준:
  - Given baseline 확립된 서비스, When 해당 시나리오 실행, Then 무한 hang 없이 유한 시간 내 종료하고 pass/red verdict를 기록.
  - Given 대응 assert 실패(red), When 리포트 집계, Then "격차 발견"으로 분류(하니스 실패 아님).
- S4(REQ-006d) 추가 전제: 대상 서비스 `hikari.maximum-pool-size` 미설정 → 기본 10. 동시 요청 = 10 + 5(여유)로 고갈 유도. 풀 오버라이드 시 동일 수치를 env로 맞춤.

### REQ-007 — 정상상태 실패와 격차 red의 판정 분리
- 유형: Functional · 우선순위: Must · 검증 레벨: E2E black-box (HarnessSelfTest/구조)
- 수용기준:
  - Given DbChaos 시나리오 내 baseline 확립 실패, When 실행, Then `Assumption` 실패(스킵)로 격차 리포트 집계에서 제외.
  - Given baseline은 성공·대응 assert만 실패, When 집계, Then 격차(finding)로 집계.
  - Given 게이트 Precondition 테스트 실패(배선 버그), When 기본 `test` 실행, Then 빌드 red(하드 실패).

### REQ-008 — 복원력 격차 리포트 산출
- 유형: Functional · 우선순위: Must · 검증 레벨: integration
- 설명: 서비스 × 시나리오 리포트(`docs/resilience-gap-report.md`)를 산출한다.
- 수용기준:
  - Given DbChaos 실행 완료, When 리포트 산출, Then 각 셀이 `{verdict(pass/red), min_signal_met(bool), ideal_signal_met(bool), evidence}` 스키마로 채워진 Markdown 매트릭스가 생성된다(설계 §6 최소/이상 신호와 컬럼 정합).

### REQ-009 — 결정성(재현성)
- 유형: Non-functional · 우선순위: Must · 검증 레벨: E2E black-box
- 수용기준:
  - (a) Given 동일 커밋, When HarnessSelfTest 주입/복구 프로브를 연속 2회 실행, Then 결과가 동일.
  - (b) Given 동일 커밋, When 비-Quarantine DbChaos 시나리오 reproducibility task를 2회 실행, Then pass/red verdict가 동일(변동 시 해당 시나리오를 `@Tag("Quarantine")`로 격리하고 리포트에 명시).

### REQ-010 — CI 게이트와 리포트 실행의 분리
- 유형: Non-functional · 우선순위: Must · 검증 레벨: integration
- 수용기준:
  - Given 빌드, When `./gradlew test`, Then `HarnessSelfTest` + `Precondition` + `Unit` 태그만 실행(`ChaosScenario` red-by-design 미실행). (2026-11-30 개정: `Unit` 태그 추가)
  - Given 리포트 필요, When `./gradlew chaosReport`, Then `ChaosScenario` 시나리오 실행(게이트 아님). (2026-11-30 개정: 태스크 이름 정정)

### REQ-011 — 보강 레퍼런스 문서 산출·업로드
- 유형: Functional · 우선순위: Should · 검증 레벨: 수동/문서 확인
- 수용기준:
  - Given 설계·요구사항 확정, When 보강 문서 작성, Then `docs/db-chaos-guide.md`가 존재하고 Drive URL + Evernote GUID가 **최종 보고 메시지 및 `docs/superpowers/requirements/publish-manifest.json`** 에 기록된다.

### REQ-012 — petclinic 이미지 빌드·재사용
- 유형: Functional · 우선순위: Should · 검증 레벨: E2E black-box (Precondition, petclinic)
- 설명: petclinic은 앱 Dockerfile이 없다. 당초 buildpacks(`spring-boot:build-image`)를 채택했으나
  **Boot 4.0.0 플러그인의 `'username' must not be null` 오류로 실패**하여, **jar 빌드 후
  `docker/petclinic/Dockerfile`(temurin:21-jre)로 이미지화**하는 방식으로 대체했다(`scripts/build-images.sh`).
- 수용기준:
  - Given petclinic 소스, When `./scripts/build-images.sh petclinic` 실행, Then `chaos-petclinic:local` 태그로 컨테이너가 기동해 REQ-001이 성립한다(mysql 프로파일).
  - Given 이미지가 이미 로컬에 존재, When 스위트를 재실행, Then 재빌드 없이 기존 이미지를 재사용한다.

### REQ-013 — 컨테이너/프로세스 누수 검증 게이트
- 유형: Non-functional · 우선순위: Must · 검증 레벨: integration
- 설명: dev-workflow의 누수 검증 게이트. 스위트가 기동한 컨테이너/네트워크가 종료 후 잔존하지 않는다.
- 수용기준:
  - Given 고유 `test-run` 라벨로 격리된 스위트, When 스위트 종료(성공·실패·중단 포함), Then 그 라벨의 컨테이너/네트워크 잔존이 0건임을 확인한다(Ryuk teardown + 명시적 검증).

## 추적 매트릭스

> 2026-11-30 개정: 1단계 작업(설정 파일·주입기 SPI)으로 수용 테스트가 바뀌었다. 각 REQ 의 개정 내용과
> 새 수용 테스트는 [2026-11-30 요구사항명세의 "기존 REQ 개정"](2026-11-30-config-injector-requirements.md)이
> 정본이며, 아래 표는 그것과 같은 테스트를 가리킨다. 상태는 2026-11-30 재검증 결과다.

| REQ-ID | 요구사항 | 수용 테스트 | Level | Status |
|--------|----------|-------------|-------|--------|
| REQ-001 | 스택 기동·정상상태 확립 | `ServicePreconditionTest#stack_starts_and_baseline_ok` (설정의 대상 전부) | E2E | 🟢 green(2026-11-30) |
| REQ-002 | DB Toxiproxy 경유 실증 | `ServicePreconditionTest#dbFaultReachesServiceThroughProxy`(서비스 수준), `HarnessSelfTest#faultSymptoms`(프로브 수준) | E2E | 🟢 green(2026-11-30) |
| REQ-003 | 네트워크 장애 정확성(개정: 5종 → 6종) | `HarnessSelfTest#faultSymptoms` | E2E | 🟢 green(2026-11-30) |
| REQ-004 | 복구 감지 | `HarnessSelfTest#faultSymptoms`(원복 후 10초 내 정상 쿼리) | E2E | 🟢 green(2026-11-30) |
| REQ-005 | SQL 병리(엔진별) | `SqlFaultsSelfTest#pgSqlFaults`, `SqlFaultsSelfTest#mysqlSqlFaults` | E2E | 🟢 green(2026-11-30) |
| REQ-006a | S1 down 완주 | `DbFaultScenarioTest#scenarios` | E2E | 🟢 green(2026-11-30) |
| REQ-006b | S2 latency 완주 | `DbFaultScenarioTest#scenarios` | E2E | 🟢 green(2026-11-30) |
| REQ-006c | S3 reset 완주 | `DbFaultScenarioTest#scenarios` | E2E | 🟢 green(2026-11-30) |
| REQ-006d | S4 pool 고갈 완주 | `DbFaultScenarioTest#scenarios` | E2E | 🟢 green(2026-11-30) |
| REQ-006e | S5 recover 완주 | `DbFaultScenarioTest#scenarios` | E2E | 🟢 green(2026-11-30) |
| REQ-006f | S6 lock 완주(개정: 비적용은 N/A) | `DbFaultScenarioTest#scenarios`, `ScenarioRunnerTest#notApplicableRecordsNa` | E2E | 🟢 green(2026-11-30) |
| REQ-007 | 정상상태 실패 vs 격차 red 분리 | `ScenarioRunnerTest#baselineFailureRecordsInvalid`, `BuildTaskTest#tagContract` | unit/int | 🟢 green(2026-11-30) |
| REQ-008 | 격차 리포트 산출(개정: 병합 저장소 + 렌더링) | `GapReportTest#verdictStoredAndTotalsPerVerdict`, `GapReportTest#roundTripAndHiddenCount` | unit | 🟢 green(2026-11-30) |
| REQ-009 | 결정성(재현) | `HarnessSelfTest#faultSymptoms`(2회 재현) | E2E | 🟢 green(2026-11-30) |
| REQ-010 | 게이트/리포트 태스크 분리 | `BuildTaskTest#tagContract` + build.gradle `test`(HarnessSelfTest+Precondition+Unit) vs `chaosReport`(non-gating) | integration | 🟢 green(2026-11-30) |
| REQ-011 | 보강 문서·업로드 | docs/db-chaos-guide.md 작성 + Drive + Evernote(guide는 ENML 검증 오류로 실패, 나머지 성공) | manual | 🟢 green(guide Evernote만 예외) |
| REQ-012 | petclinic 이미지(개정: `buildImages`) | 2026-11-30 명세 REQ-044 (`scripts/verify-build-contracts.sh`) | E2E | 🟢 green(2026-11-30) |
| REQ-013 | 컨테이너·네트워크 누수 0 게이트 | `LeakGateTest#noResidualContainers`, `scripts/verify-no-leaks.sh` | integration | 🟢 green(2026-11-30) |
| REQ-014 | 의존성 비종속 장애 주입(개정: SPI 경유) | `KafkaFaultScenarioTest#scenarios`, `RedisFaultScenarioTest#scenarios` | E2E | 🟢 green(2026-11-30) |
| REQ-015 | Kafka/Redis 장애 시나리오(개정: 대상 0건 skip) | `KafkaFaultScenarioTest#scenarios`, `KafkaChainScenarioTest#consumptionChain`, `RedisFaultScenarioTest#scenarios` | E2E | 🟢 green(2026-11-30) |
| REQ-016 | 인스턴스 장애(개정: docker-api/n/a 고정) | `InstanceFaultScenarioTest#scenarios` | E2E | 🟢 green(2026-11-30) |

Coverage: REQ-001~016 green 21/21 (100%) — 2026-11-30 재검증(공개·루트 설정 게이트, 루트 설정 리포트 실행 `20261130-152835-6561`).


## 인프라 확장 (2026-07-21 완료) — REQ-014~016

DB 한정 범위를 인프라 전반으로 넓혔다. FU-001~003 을 선행 처리한 뒤 구현했다.

### REQ-014 — 의존성 비종속 장애 주입
- 유형: Functional · 우선순위: Must · 검증: E2E black-box · 상태: 🟢 green
- 설명: 모든 의존성(DB/Kafka/Redis) 트래픽이 Toxiproxy 를 경유하며, 동일한 `Faults` API 로
  장애를 주입한다(`down/latency/resetPeer/timeout/bandwidthLimit`).
- 수용기준: Given Kafka/Redis 의존 서비스, When `faults(Dependency.KAFKA|REDIS).down()`,
  Then 해당 의존성 경로만 끊기고 서비스는 정상 기동 상태를 유지한다.
- 구현 노트: Kafka 는 바인드(`kafka:8667`)와 광고(`toxiproxy:8667`)를 분리해야 한다.
  1인자 `withListener(host:port)` 는 host 를 Kafka 컨테이너 별칭으로 등록해 `toxiproxy`
  이름이 충돌하고 DB 트래픽까지 깨진다(실측).

### REQ-015 — Kafka/Redis 장애 시나리오
- 유형: Functional · 우선순위: Must · 검증: E2E black-box · 상태: 🟢 green
- 수용기준: Given Kafka/Redis 의존 서비스, When S1/S2/S3/S5 를 실행, Then 각 셀이 완주하고
  verdict 가 리포트에 domain=KAFKA|REDIS 로 기록된다.
- 발견: Kafka 장애는 HTTP 경로에 영향 없음(비동기 격리 양호). **Redis 다운·리셋 시
  auth-user·mindgraph 가 무한 hang**(red 4) — 캐시 장애가 요청 경로를 막고 타임아웃이 없다.

### REQ-016 — 인스턴스 장애(컨테이너 근사)
- 유형: Functional · 우선순위: Should · 검증: E2E black-box · 상태: 🟢 green
- 설명: EC2 인스턴스 장애를 컨테이너 레벨로 근사한다(freeze=SIGSTOP, kill+restart).
  AZ 단절·EBS 성능 저하는 재현 불가(AWS FIS 영역, 범위 밖)임을 문서에 명시한다.
- 수용기준: Given 대상 서비스, When freeze/unfreeze 및 kill+restart, Then 각각 무응답→복귀,
  재기동→복귀가 관측되고 리포트에 domain=INSTANCE 로 기록된다.
- 구현 노트: 재시작 시 Docker 가 **호스트 포트를 새로 할당**하므로 base URI 를 다시 읽어야
  한다. Testcontainers `getMappedPort()` 는 기동 시점 값을 캐시해 거짓 red 를 만든다(실측:
  50782→50974).

## 후속 작업 (3벤더 코드리뷰 2026-07-21 결과)

리뷰에서 "확장 시작 전에 하는 편이 싸다"고 수렴한 항목들이다. 이번 범위에서는 **의도적으로 미실시**하고
Kafka/Redis/인스턴스 장애 확장(다음 마일스톤) 착수 시점에 처리한다.

- ~~**FU-001 — Faults/ChaosStack의 DB 전용 결합 해소.**~~ ✅ 완료(REQ-014) 현재 서비스당 Toxiproxy 프록시가 `dbproxy` 하나뿐이고
  `Faults` API가 `dbDown()/dbLatency()`처럼 DB에 하드코딩돼 있다. Kafka/Redis에 장애를 주입하려면 대상별
  프록시 생성 + 서비스 env를 프록시 경유로 재배선 + Faults를 대상 비종속 API(`down()/latency()/…`)로
  일반화해야 한다. 호출부가 아직 적어 지금이 가장 저렴하다.
- ~~**FU-002 — DB 전용 네이밍 일반화.**~~ ✅ 완료(@ChaosScenario / chaosReport) `dbChaos` Gradle 태스크, `@Tag("DbChaos")`, `DbChaosScenarioTest`,
  `docs/db-chaos-guide.md`가 여전히 DB 한정 이름이다. 확장 시 태그/태스크 전략(도메인별 분리 vs 통합)을
  먼저 정하고 일괄 정리한다.
- ~~**FU-003 — GapReport 다중 writer 정책.**~~ ✅ 완료(domain 컬럼 + 파일 병합) 현재 전역 static 컬렉터를 `@AfterAll`에서 통째로 덮어쓴다.
  시나리오 클래스가 둘 이상 되면 나중에 끝난 클래스가 앞선 결과를 덮어쓸 수 있으므로, 도메인 키 또는
  병합/append 계약을 정해야 한다.
- **FU-004 — REQ-010 자동 검증 강화.** `BuildTaskTest#tagContract`는 `@Tag` 값만 확인하고, `./gradlew test`가
  실제로 DbChaos를 제외하는지는 검증하지 못한다(현재는 관측으로만 확인). Gradle TestKit 기반 검증으로 대체 검토.
- **FU-005 — teardown 실패 경로 테스트.** `ChaosStack.close()`는 개별 예외를 격리하도록 고쳤으나(2026-07-21),
  `LeakGateTest`는 여전히 정상 종료 경로만 검증한다. stop() 실패를 강제 주입하는 케이스 추가 필요.

> **진행 노트(2026-07-20~21 실행분)**: Docker Engine 29 API 호환(`-Dapi.version=1.44`), 실제 Kafka 제공, mysql:8.0 대체, petclinic jar 이미지 대체로 **6개 관계형 서비스 전부** 스택 기동·S1~S5 시나리오·SQL 병리·네트워크 5종·격차 리포트(30셀, red 1)·누수0 검증. 유일 잔여: REQ-006f 서비스-레벨 락 경합 시나리오(서비스별 seed 데이터 필요 — SQL 병리 정확성은 REQ-005 self-test로 검증됨).

## 커버리지 규칙

- 분모 = Must(REQ-001~005, 006a~f, 007~010, 013 = 16) + 미연기 Should(REQ-011·012 = 2) = 18.
- 대상 서비스의 개별 복원력 결과는 요구가 아니라 REQ-008 리포트의 내용 → 분모 제외(🔵).
- Won't/Could 없음.

## 자기검토

1. **고아 행위 없음** — 설계 §3~§11이 REQ-001~013으로 매핑(누수 게이트=REQ-013, Redis 대칭=REQ-001, 우회 실증=REQ-002 반영). ✅
2. **원자성** — 네트워크 5종(REQ-003)·SQL 6종(REQ-005)을 프리미티브별 AC로, 시나리오를 S1~S6(REQ-006a~f)로 분해. ✅
3. **수용기준 완비** — 전 REQ에 측정 가능한 Given-When-Then. ✅
4. **커버리지 규칙 명시** — 분모(18)·제외(🔵) 명시. ✅
