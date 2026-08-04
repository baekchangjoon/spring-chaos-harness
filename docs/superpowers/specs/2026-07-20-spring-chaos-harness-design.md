# Spring 서비스 DB 장애 대응 결정적 카오스 통합 테스트 — 설계문서

- 작성일: 2026-07-20
- 상태: 설계(brainstorming 산출물) — 3-벤더 리뷰 반영 개정본. 요구사항명세/구현 이전
- 프로젝트 경로: `<workspace>/spring-chaos-harness` (구 `noisia`에서 rename)

## 1. 배경과 문제

`spring-petclinic`과 `tainted-spring-msa` 계열 서비스들은 관계형 DB(MySQL/PostgreSQL)에
의존한다. 이 서비스들이 **DB 장애 상황(다운·지연·커넥션 리셋·락 경합 등)에서 상황에 맞게
대응하는지**를 확인하고 싶다. 대응 코드(타임아웃·재시도·서킷브레이커·폴백·재접속)는 서비스마다
**있기도 하고 없기도 하다(섞여 있다)**. 목표는 "잘 되는지 확인"이 아니라 **어디가 미비한지
드러내는 것**이다.

핵심 관점: **DB가 아니라 "서비스"가 테스트 대상(SUT)이고, DB는 장애를 주입하는 지점**이다.
장애 재현은 반드시 **결정적(deterministic)** 이어야 회귀 스위트로 재사용할 수 있다.

## 2. 목표 / 비목표

### 목표
- 대상 서비스별로 DB 장애를 **결정적으로 주입**하고, 서비스의 **관측된 대응 행동**을 out-of-process(HTTP)로 검증한다.
- assertion은 **"있어야 할 복원력 대응"** 을 검증한다. 대응이 미비하면 테스트가 **red**가 되고, 그 red 목록이 곧 산출물(복원력 격차 리포트)이다.
- 대상 레포를 **수정하지 않는다**(블랙박스). 하니스는 현재 경로의 **독립 프로젝트**다.
- 장애 카탈로그는 **네트워크 계층(Toxiproxy) + DB-native SQL 병리(noisia식)** 를 모두 포함한다.

### 비목표
- 대상 서비스의 복원력 결함을 **고치는 것**은 이 프로젝트 범위가 아니다(드러내기만 한다).
- 인프라 계층 카오스(노드 kill, 네트워크 파티션 등 non-DB)는 범위 밖.
- 성능/부하 벤치마크가 아니다(장애 대응 검증이 목적).
- Redis-only 서비스(notification·counseling)와 무DB 게이트웨이(bff-gateway)는 이번 범위 밖(관계형 DB 장애만).
- **DB 이외의 보조 의존성(Redis·Kafka·sibling 서비스)에는 장애를 주입하지 않는다.** DB를 유일한 독립변수로 격리하기 위해 healthy하게 제공한다.

## 3. 대상 서비스 지형 (repo 근거)

서비스 디렉터리는 `tainted-spring-<name>` 접두사를 가진다(예: `tainted-spring-auth-user`).
petclinic은 다른 경로(`<workspace>/spring-petclinic`)에 있다.

| 서비스(디렉터리) | DB | 포트 | 보조 의존성(healthy 제공) | 이미지 확보 | docker 프로파일 datasource(하드코딩) |
|---|---|---|---|---|---|
| spring-petclinic | MySQL/PostgreSQL/H2(프로파일) | 8080 | 없음 | **Dockerfile 없음** → buildpacks | `application-{mysql,postgres}.properties` |
| tainted-spring-auth-user | MySQL | 8081 | **Redis** | Dockerfile | `jdbc:mysql://mysql:3306/authuser` |
| tainted-spring-community | MySQL | 8085 | **Kafka** | Dockerfile | `jdbc:mysql://mysql:3306/community` |
| tainted-spring-analytics | PostgreSQL | 8086 | **Kafka** | Dockerfile | `jdbc:postgresql://postgres:5432/analytics` |
| tainted-spring-mindgraph | PostgreSQL | 8083 | **Redis, Kafka, diary(HTTP)** | Dockerfile | `jdbc:postgresql://postgres:5432/mindgraph` |
| tainted-spring-diary | PostgreSQL | 8082 | **Kafka** | Dockerfile | `jdbc:postgresql://postgres:5432/diary` |

- 대상: **petclinic + 관계형 DB 5개 = 6개 서비스**.
- **보조 의존성 근거**: community·analytics·mindgraph·diary는 `application-docker.yml`에 `spring.kafka.bootstrap-servers: kafka:29092` + `spring-kafka` 의존 + `@KafkaListener`/publisher를 갖는다(확인: 각 `src/main`; analytics `AnalyticsKafkaListener`, mindgraph `DiaryCreatedConsumer`, diary `DiaryEventListener`). auth-user는 Kafka 없이 Redis만 사용. mindgraph는 Redis+Kafka+diary(HTTP) 모두 의존.
- **이미지**: 5개 msa 서비스는 루트 `Dockerfile` 존재 → 빌드 가능. **petclinic은 앱 Dockerfile이 없다**(`.devcontainer/Dockerfile`만 존재, `k8s/petclinic.yml`은 prebuilt `dsyer/petclinic` 참조). → petclinic은 **소스에서 이미지 빌드**한다(§9 결정성 원칙 부합). prebuilt 태그는 드리프트 위험으로 채택하지 않는다. **갱신(구현 결과)**: 당초 `./mvnw spring-boot:build-image`(Buildpacks)를 채택했으나 Boot 4.0.0 플러그인의 `'username' must not be null` 오류로 실패 → **jar 빌드 + `docker/petclinic/Dockerfile`(temurin:21-jre)** 로 대체했다(`scripts/build-images.sh`).
- 빌드 도구는 maven(auth-user·community·analytics·mindgraph)과 gradle(diary) 혼재하나, **블랙박스 하니스는 빌드 도구에 무관**(이미지만 소비).

## 4. 아키텍처 (Testcontainers 자체 소유 하니스)

```
[JUnit5 test] --HTTP--> [service container] --JDBC--> [Toxiproxy] --> [MySQL/PG container]
                              |                            ^
              (Redis/Kafka/diary aux: healthy)   toxic on/off (down/latency/reset/limit)
                                                           |
                        [side JDBC connection] --SQL 병리(락/데드락/temp-file)--> [동일 DB]
```

- **컨테이너 수명을 하니스가 소유** → 매 실행 동일 상태에서 시작(결정적). 외부 compose 스택 불필요.
- 서비스 컨테이너는 `SPRING_PROFILES_ACTIVE=docker`(petclinic은 `mysql`/`postgres`)로 뜨되, **DB 연결만 Toxiproxy로 우회**한다.
  - docker 프로파일이 DB 호스트를 리터럴 하드코딩하므로, **OS 환경변수가 profile 파일보다 우선**한다는 Spring Boot 프로퍼티 소스 순서를 이용해 `SPRING_DATASOURCE_URL/USERNAME/PASSWORD`로 오버라이드한다(§5a 매트릭스).
- **보조 의존성(Redis·Kafka·diary)은 healthy 컨테이너로 제공**한다(장애 미주입). 이유: DB를 유일한 독립변수로 격리. 특히 **Kafka를 제공하지 않으면 Actuator `KafkaHealthIndicator`가 `/actuator/health`를 DOWN으로 만들어, DB 장애 주입 전에 컨테이너 readiness 판정 자체가 깨진다**(4개 서비스가 `management.endpoints.web.exposure.include: health` 노출). 따라서:
  - **기본**: community·analytics·mindgraph·diary 스택에 **healthy `KafkaContainer`**를 함께 기동하고 `SPRING_KAFKA_BOOTSTRAP_SERVERS`를 오버라이드.
  - **경량 대안(문서화)**: 해당 서비스에 `MANAGEMENT_HEALTH_KAFKA_ENABLED=false`를 주어 health 지표만 제외(단, @KafkaListener 백그라운드 재연결 로그 노이즈는 남음). **Phase 0(diary)에서 어느 쪽이 필요한지 실검증 후 확정.**
  - mindgraph의 diary 의존은 **WireMock 스텁으로 대체**(격리·속도). 실제 diary 컨테이너는 자체 PG+Kafka를 끌어와 스택을 무겁게 하므로 채택하지 않는다. 스텁 계약은 mindgraph가 호출하는 `/internal/diaries/{id}/content` 등(요구사항명세에서 고정).
- **SQL-native 병리**는 하니스가 **별도 JDBC 커넥션**으로 같은 DB에 붙어 락/데드락/temp-file을 유발한다(§5 엔진별 어댑터).

## 5. 핵심 컴포넌트

각 컴포넌트는 단일 책임을 갖고 인터페이스로만 소통한다.

- **`ChaosTarget`** — 서비스 1개를 서술하는 불변 값 객체. 필드:
  - 서비스 디렉터리/이미지 참조(Dockerfile 경로 또는 buildpacks 빌드 지시), DB 종류(MySQL/PG), DB/스키마명, 서비스 포트,
  - health 엔드포인트(기본 `/actuator/health`),
  - 정상상태 검증용 read 엔드포인트,
  - **DB를 건드리는 자극 수단**: `HTTP write` | `Kafka publish` | `side-JDBC seed` 중 하나(예: analytics/mindgraph는 HTTP write가 없고 Kafka 소비 경로로 DB를 쓰므로 Kafka publish 또는 side-JDBC seed 사용),
  - 보조 의존성 목록(Redis/Kafka/diary).
- **`ChaosStack`** — JUnit5 확장(또는 베이스 클래스). 하나의 `ChaosTarget`을 받아 `Network` + DB 컨테이너 + `ToxiproxyContainer` + (필요 시 Redis/Kafka/diary) + 서비스 컨테이너를 배선·기동하고, 서비스 base URI와 `Faults` 핸들을 노출한다. 종료 시 전량 teardown(Ryuk).
- **`Faults`** — 장애 주입 API. 네트워크(Toxiproxy): `dbDown()`/`dbRecover()`(proxy disable/enable), `dbLatency(ms)`, `dbResetPeer()`, `dbTimeout()`, `dbBandwidthLimit()`(풀 고갈 유도용). **SQL-native는 DB엔진 어댑터로 분리**(`PgSqlFaults` / `MySqlFaults`):
  - PostgreSQL: `pg_sleep`, `pg_advisory_lock`, `SELECT … FOR UPDATE`(락), 2트랜잭션 데드락, 대용량 정렬로 temp-file 유발.
  - MySQL: `SELECT … FOR UPDATE`(락), 2트랜잭션 데드락. **temp-file 병리는 PG 전용**(MySQL엔 동일 API를 약속하지 않음).
- **`DbChaos`** — `@Tag("DbChaos")` 마커(대상 서비스 시나리오, red 허용). **`HarnessSelfTest`** — `@Tag("HarnessSelfTest")` 마커(하니스 정확성, 항상 green).

각 시나리오 공통 골격: **정상상태 확립 → 장애 주입 → 원하는 대응 assert → 복구 주입 → 정상 복귀 assert.** 무한 hang은 Awaitility 타임아웃으로 실패 처리한다.

### 5a. 서비스별 필수 env 오버라이드 매트릭스

| 서비스 | 프로파일 | DB URL 스킴 | 자격증명(docker 기본) | Redis 키 | Kafka |
|---|---|---|---|---|---|
| petclinic | `mysql`/`postgres` | 프로파일별 | 프로파일별(petclinic/petclinic) | — | — |
| auth-user | docker | `jdbc:mysql://` | root / rootpw | `SPRING_DATA_REDIS_HOST/PORT` | — |
| community | docker | `jdbc:mysql://` | root / rootpw | — | `SPRING_KAFKA_BOOTSTRAP_SERVERS` |
| analytics | docker | `jdbc:postgresql://` | postgres / postgrespw | — | `SPRING_KAFKA_BOOTSTRAP_SERVERS` |
| mindgraph | docker | `jdbc:postgresql://` | postgres / postgrespw | `SPRING_REDIS_HOST/PORT`(Boot 2.7.18 레거시 키) | `SPRING_KAFKA_BOOTSTRAP_SERVERS` + `SERVICES_DIARY_URL`(→WireMock) |
| diary | docker | `jdbc:postgresql://` | postgres / postgrespw | — | `SPRING_KAFKA_BOOTSTRAP_SERVERS` |

- Testcontainers DB 컨테이너의 계정/DB명을 위 docker 기본값과 **일치**시키거나, 불일치 시 `SPRING_DATASOURCE_USERNAME/PASSWORD`로 함께 오버라이드한다(URL만으로 불충분).
- Redis 프로퍼티 키는 Spring Boot 버전에 따라 다르다(확정): **auth-user(Boot 3.3.5)=`SPRING_DATA_REDIS_HOST/PORT`**, **mindgraph(Boot 2.7.18)=`SPRING_REDIS_HOST/PORT`**.
- Redis도 Kafka와 동일하게 `RedisHealthIndicator`가 미제공 시 `/actuator/health`를 DOWN으로 만들 수 있으므로, auth-user·mindgraph에 healthy Redis 컨테이너를 제공한다(대칭).

## 6. 장애 카탈로그와 기대 대응 매트릭스 (초안 — 요구사항명세에서 REQ-ID로 정련)

각 시나리오는 **최소 합격 신호**(반드시 충족)와 **이상적 신호**(있으면 우수)를 분리한다.
대상 서비스에 복원력 매핑(Resilience4j 등)이 거의 없어 대부분 500/커넥션오류/hang이 흔하므로,
"최소 합격"은 관측 가능한 하한(유한 시간 내 non-hang, 스레드/풀 미고갈, 복구 후 정상)으로 둔다.

| # | 장애(주입 수단) | 최소 합격 신호 | 이상적 신호 |
|---|---|---|---|
| S1 | DB down — proxy disable | 유한 시간 내 응답(hang 없음), 스레드풀 미고갈 | 503/degraded 명시 |
| S2 | DB 지연 +Nms — latency toxic | 요청이 상한 시간 내 종료 | 쿼리/요청 타임아웃으로 빠른 실패 |
| S3 | 커넥션 중간 리셋 — reset_peer | 깔끔한 에러, 상태 오염/중복 없음 | 안전한 재시도 후 성공 |
| S4 | 커넥션풀 고갈 — latency + 동시요청 | 무한 대기 없음, 복구 | 유계 대기 후 503 |
| S5 | 일시 장애 후 복구 — disable→enable | 복구 후 정상 응답 | 자동 재접속·풀 회복(수동 개입 불필요) |
| S6 | 행 락 대기/데드락 — side JDBC SQL | 유한 시간 내 종료, 데이터 무결성 | 락/statement 타임아웃, 적절한 에러 |

- **S4 전제**: 5개 msa 서비스 모두 `hikari.maximum-pool-size` 미설정 → **HikariCP 기본값 10** 가정. 동시 요청 수 = 10 + 여유분으로 고갈 유도(요구사항명세에서 서비스별 재확인).
- **S6 엔진 적용**: PG(analytics·mindgraph·diary)는 락/데드락/temp-file, MySQL(auth-user·community)은 락/데드락만.
- 각 시나리오는 **서비스별 적용 가능성**을 판정한다(예: 읽기 전용 경로엔 S3 쓰기 오염 무의미). 요구사항명세 추적 매트릭스에서 서비스×시나리오 셀 단위로 REQ-ID를 부여한다.

## 7. assertion 전략 — "문제점 드러내기"

- 모든 서비스 시나리오는 **원하는 복원력 행동**을 assert한다. 대응이 없으면 **red**가 되고, 이 red가 산출물이다(제거·완화하지 않는다 — outer 루프의 정상적 red).
- **판정 규칙(정상상태 vs 격차 구분)**: 시나리오는 두 단계로 나뉜다.
  - **정상상태 확립 단계 실패**(장애 주입 전 baseline: 엔드포인트 계약·스키마·컨테이너 기동) → **하니스 배선 버그로 간주**. JUnit `Assumption` 실패(또는 별도 `@Tag("Precondition")`)로 처리해 **하드 실패로 분리**하고 복원력 격차 리포트 집계에서 제외한다.
  - **장애 대응 assert 단계 실패**(정상상태는 확립됐으나 장애 대응 미비) → **격차(finding)로 집계**.
- 따라서 격차 리포트의 red는 "정상상태가 확립된 뒤의 대응 실패"만 담는다.
- **하니스 자체 정확성**은 `HarnessSelfTest`로 검증한다: 장애가 실제로 주입되는가(주입 시 DB 접근이 실제 실패/지연), 복구가 실제로 감지되는가. **이 self-test는 100% green이어야 한다.**
- **CI 게이트**: 기본 `test` 태스크는 **`HarnessSelfTest` + `Precondition`을 실행**(green 게이트). Precondition(정상상태 확립)은 배선 정확성이므로 실패 시 빌드 red가 정상이다. `DbChaos`는 **별도 non-gating Gradle task/job**(리포트 산출용)으로 실행한다. red-by-design 시나리오가 CI 빌드를 상시 실패시키지 않게 한다.
- **정상상태 실패 표현 방식(확정)**: 게이트 대상 Precondition 테스트는 **`@Tag("Precondition")` + assert 하드 실패**(빌드 red). DbChaos 시나리오 **내부**의 baseline 확립 실패는 **JUnit `Assumption` 실패**로 처리해 그 시나리오를 격차 집계에서 제외(스킵)한다.
- 산출물: 서비스×시나리오의 pass(대응 있음)/red(대응 미비)를 모은 **복원력 격차 리포트**(`docs/`).

## 8. E2E/수용 테스트 명세 (dev-workflow 요구)

이 프로젝트에서 **E2E(최고 실현 수준)의 outer 루프 = out-of-process 블랙박스 카오스 시나리오 테스트** 자체다. 각 시나리오는 실제 서비스 컨테이너를 HTTP로 구동하며 검증한다.

- 수용 기준(Definition of Done):
  1. 6개 대상 서비스 각각에 대해, 적용 가능한 S1~S6 시나리오가 **하니스에서 실행 가능**(컨테이너 기동·보조의존 healthy·장애 주입·구동·판정이 동작)해야 한다.
  2. **하니스 self-test 100% green**(장애 주입/복구 감지의 정확성).
  3. **정상상태 확립 단계가 모든 대상 서비스에서 성공**(precondition 하드 실패 0건) — 배선 정확성 보장.
  4. 각 서비스×시나리오의 pass/red가 **복원력 격차 리포트로 산출**되어야 한다.
  5. 결정성: 동일 커밋에서 반복 실행 시 pass/red 판정이 **재현**되어야 한다(플래키 아님).
- 요구사항명세(`requirements-spec`)가 이 수용 기준을 REQ-ID + Given-When-Then으로 원자화하고, 각 테스트는 `@DisplayName`에 REQ-ID를 참조한다(Given=정상상태, When=장애, Then=대응).

## 9. 결정성 보장

- Testcontainers가 컨테이너 이미지·수명을 고정 → 외부 상태 의존 제거. petclinic 이미지는 jar+temurin Dockerfile 로 소스에서 빌드 후 **로컬 캐시**(반복 빌드 회피, 재현성 유지).
- 장애 주입/복구는 **코드로 명시적 on/off**(Toxiproxy API, side JDBC 트랜잭션) → 타이밍 레이스 최소화.
- 시간 의존은 Awaitility의 명시적 폴링/타임아웃으로 표현(sleep 금지).
- SQL 병리는 side 커넥션이 **명시적으로 락을 잡고 해제**하는 결정적 순서(begin → SUT 호출 → assert → rollback)로 구성.
- **타이밍 민감 시나리오(S4 풀 고갈, S6 락 경합)**: 고정 스레드 수·(가능 시)풀 설정 오버라이드·락 보유 순서를 시나리오별로 규정한다. 그래도 재현이 흔들리면 `@Tag("Quarantine")`로 격리해 게이트/리포트 신뢰성을 지킨다.

## 10. 리스크와 대응

| 리스크 | 대응 |
|---|---|
| 6개 서비스 이미지 빌드·기동 시간/실패 | **Phase 0 스파이크**: diary(PG)로 이미지 빌드→Kafka healthy 배선→Toxiproxy DB 우회→S1 1개 시나리오 end-to-end를 먼저 못 박는다. 실패 시 in-process 폴백 재논의. |
| **Kafka 미제공 시 readiness DOWN** | Phase 0에서 healthy KafkaContainer vs `MANAGEMENT_HEALTH_KAFKA_ENABLED=false` 중 필요한 방식을 실검증해 확정. |
| DB 호스트 하드코딩으로 Toxiproxy 우회 불가 | `SPRING_DATASOURCE_URL/USERNAME/PASSWORD` env 오버라이드(OS env > profile). Phase 0 확인. |
| petclinic 앱 Dockerfile 부재 | jar 빌드 + `docker/petclinic/Dockerfile` 로 이미지화(`scripts/build-images.sh`), 캐시. |
| 보조 의존성(Redis/Kafka/diary) 미제공 시 부팅/health 실패 | healthy 컨테이너로 제공(장애 미주입). |
| 대상 테스트 red를 CI가 "빌드 실패"로 처리 | DbChaos(리포트)와 HarnessSelfTest(게이트)를 태그·task로 분리(§7). |
| 정상상태 확립 실패가 격차 red로 오집계 | precondition을 Assumption/하드실패로 분리(§7). |
| SQL 병리 엔진차 | PG/MySQL Faults 어댑터 분리(§5). |

## 11. 산출물과 디렉터리 구조

```
spring-chaos-harness/
├─ build.gradle / settings.gradle    # Java 21, JUnit5, Testcontainers(mysql/postgresql/toxiproxy/kafka),
│                                     #   REST Assured, Awaitility, AssertJ
├─ docs/
│  ├─ superpowers/specs/…-design.md  # 본 문서
│  ├─ superpowers/requirements/…     # 요구사항명세(다음 단계)
│  ├─ db-chaos-guide.md              # 보강 MD: Spring DB 장애 카오스 테스트 레퍼런스(한국어)
│  └─ resilience-gap-report.md       # 산출물: 서비스별 복원력 격차
└─ src/test/java/com/chaos/
   ├─ support/{ChaosTarget,ChaosStack,Faults,PgSqlFaults,MySqlFaults,DbChaos,GapReport}.java
   ├─ selftest/HarnessSelfTest.java
   ├─ report/GapReportTest.java        # REQ-008 리포트 산출
   ├─ build/BuildTaskTest.java         # REQ-010 게이트/리포트 task 분리
   └─ {Petclinic,AuthUser,Community,Analytics,Mindgraph,Diary}DbChaosTest.java
```

- petclinic 카오스는 **`mysql` 프로파일**(자격증명 petclinic/petclinic)로 고정한다.
- **컨테이너 누수 검증**: 스위트는 고유 `test-run` 라벨/Testcontainers 세션으로 격리하고, 종료 후 그 라벨의 잔존 컨테이너/네트워크가 0인지 확인한다(dev-workflow 누수 게이트, REQ-013).

- 스택 규범(JUnit5 + REST Assured + Awaitility + AssertJ + 태그 기반 실행)은 기존 **`<workspace>/tainted-spring-blackbox-tests`**(build.gradle, `@BlackBox` 태그, out-of-process HTTP 구동)의 컨벤션을 계승하되, 컨테이너 수명·장애 제어를 위해 Testcontainers + Toxiproxy를 추가한다.
- 산출 문서(보강 MD, 격차 리포트)는 한국어로 작성하고 Google Drive `Markdown/spring-chaos-harness/` + Evernote에 업로드한다.

## 12. 완료 정의 (요약)

- 하니스가 6개 서비스에 대해 시나리오를 실행 가능(§8-1), 보조의존 healthy 배선 포함.
- 하니스 self-test 100% green(§8-2), 정상상태 확립 하드실패 0건(§8-3).
- 복원력 격차 리포트 산출(§8-4).
- 결정성 재현(§8-5).
- 보강 MD 문서 작성·업로드.

## 13. 3-벤더 리뷰 판정 로그 (2026-07-20)

Claude Sonnet(design-doc-reviewer) · Gemini 3.5 Flash(High) · Cursor(auto) 3인 교차 리뷰. 전건 수용, 거부 없음.

- **Kafka 보조 의존성 누락(critical, 3인 수렴)**: 수용 → §3 표·§4·§5a·§10 반영. 자체 grep으로 재검증(community·analytics·mindgraph·diary = spring-kafka + KafkaContainer; auth-user 제외).
- **petclinic 앱 Dockerfile 부재(critical, 3인 수렴)**: 수용 → 소스 빌드 채택(§3·§9). prebuilt `dsyer/petclinic`은 드리프트로 거부. (구현 시 buildpacks 실패로 jar+temurin 으로 대체 — §3 갱신 참조.)
- **SQL 병리 MySQL/PG 엔진차(Cursor·Gemini)**: 수용 → Faults 엔진 어댑터 분리(§5), temp-file은 PG 전용(§6).
- **datasource 오버라이드 불완전(Cursor·Gemini)**: 수용 → §5a env 매트릭스 신설(URL+USER+PW, PG 스킴, Redis 키 차이).
- **DbChaos 기본 태그 vs red-by-design 충돌(Cursor)**: 수용 → 기본 test=self-test만, DbChaos 별도 task(§7).
- **정상상태 실패 ≠ 격차 red(Claude)**: 수용 → precondition Assumption/하드실패 분리(§7·§8-3).
- **Hikari 기본 풀=10 미기재(Claude)**: 수용 → S4 전제 명시(§6).
- **write 경로가 Kafka(Cursor)**: 수용 → ChaosTarget 'DB 자극 수단' 필드(§5).
- **최소 합격 vs 이상 신호(Cursor)**: 수용 → 매트릭스 2신호 분리(§6).
- **health path·서비스명 prefix·컨벤션 출처·풀고갈 수단·플래키 quarantine(소소)**: 수용 → §3·§5·§9·§11 반영.
