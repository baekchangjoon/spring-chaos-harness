# Spring 서비스 DB 장애 대응 결정적 카오스 통합 테스트 — 설계문서

- 작성일: 2026-07-20
- 상태: 설계(brainstorming 산출물) — 요구사항명세/구현 이전
- 프로젝트 경로: `/Users/changjoonbaek/workspace_claude-code/spring-db-chaos-tests` (구 `noisia`에서 rename)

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

## 3. 대상 서비스 지형 (repo 근거)

| 서비스 | DB | 포트 | 보조 의존성 | docker 프로파일 datasource(하드코딩) |
|---|---|---|---|---|
| spring-petclinic | MySQL/PostgreSQL/H2(프로파일) | 8080 | 없음 | 프로파일별 `application-{mysql,postgres}.properties` |
| auth-user | MySQL | 8081 | **Redis** | `jdbc:mysql://mysql:3306/authuser` |
| community | MySQL | 8085 | 없음 | `jdbc:mysql://mysql:3306/community` |
| analytics | PostgreSQL | 8086 | 없음 | `jdbc:postgresql://postgres:5432/analytics` |
| mindgraph | PostgreSQL | 8083 | **Redis, diary(HTTP)** | `jdbc:postgresql://postgres:5432/mindgraph` |
| diary | PostgreSQL | 8082 | 없음 | `jdbc:postgresql://postgres:5432/diary` |

- 대상: **petclinic + 관계형 DB 5개 = 6개 서비스**.
- 각 서비스는 `Dockerfile`이 있어 이미지 빌드 가능. 빌드 도구는 maven(auth-user·community·analytics·mindgraph)과 gradle(diary) 혼재하나, **블랙박스 하니스는 빌드 도구에 무관**(이미지만 소비).

## 4. 아키텍처 (Testcontainers 자체 소유 하니스)

```
[JUnit5 test] --HTTP--> [service container] --JDBC--> [Toxiproxy] --> [MySQL/PG container]
                              |                            ^
                     (Redis/diary aux: healthy)   toxic on/off (down/latency/reset/timeout/pool)
                                                           |
                        [side JDBC connection] --SQL 병리(락/데드락/temp-file)--> [동일 DB]
```

- **컨테이너 수명을 하니스가 소유** → 매 실행 동일 상태에서 시작(결정적). 외부 compose 스택 불필요.
- 서비스 컨테이너는 `SPRING_PROFILES_ACTIVE=docker`로 뜨되, **DB 연결만 Toxiproxy로 우회**한다.
  - docker 프로파일이 DB 호스트를 하드코딩하므로, **`SPRING_DATASOURCE_URL` 환경변수로 오버라이드**한다(Spring Boot relaxed binding: env가 yaml을 이김). 값은 `jdbc:mysql://<toxiproxy-alias>:<proxyPort>/<db>` 형태.
  - petclinic은 `SPRING_PROFILES_ACTIVE=mysql`(또는 postgres) + 동일한 datasource URL 오버라이드.
- **보조 의존성(Redis, diary)은 healthy 컨테이너로 제공**한다. DB 장애를 유일한 독립변수로 격리하기 위함(Redis/diary에는 장애를 주입하지 않는다).
  - mindgraph의 diary 의존은 실제 diary 컨테이너를 함께 띄우거나, 그 시나리오에 필요 없으면 WireMock 스텁으로 대체(요구사항명세에서 시나리오별로 확정).
- **SQL-native 병리**는 하니스가 **별도 JDBC 커넥션**으로 같은 DB에 붙어 락/데드락/temp-file을 유발한다(noisia의 접근을 결정적으로 재현).

## 5. 핵심 컴포넌트

각 컴포넌트는 단일 책임을 갖고 인터페이스로만 소통한다.

- **`ChaosTarget`** — 서비스 1개를 서술하는 불변 값 객체. 필드: 이미지 참조(Dockerfile 경로 또는 prebuilt 태그), DB 종류(MySQL/PG), DB/스키마명, 서비스 포트, health 엔드포인트, 정상상태 검증용 read/write 엔드포인트, 보조 의존성 목록.
- **`ChaosStack`** — JUnit5 확장(또는 베이스 클래스). 하나의 `ChaosTarget`을 받아 `Network` + DB 컨테이너 + `ToxiproxyContainer` + (필요 시 Redis/diary) + 서비스 컨테이너를 배선·기동하고, 서비스 base URI와 `Faults` 핸들을 노출한다. 종료 시 전량 teardown(Ryuk).
- **`Faults`** — 장애 주입 API. 네트워크: `dbDown()`, `dbRecover()`, `dbLatency(ms)`, `dbResetPeer()`, `dbTimeout()`, `dbPoolExhaust()`. SQL-native: `holdRowLock(table,id)`, `induceDeadlock()`, `fillTempFiles()`.
- **`DbChaos`** — `@Tag("DbChaos")` 마커. `test` 태스크 기본 실행 태그.
- **서비스별 테스트 클래스** — `PetclinicDbChaosTest`, `AuthUserDbChaosTest`, `CommunityDbChaosTest`, `AnalyticsDbChaosTest`, `MindgraphDbChaosTest`, `DiaryDbChaosTest`.

각 시나리오 공통 골격: **정상상태 확립 → 장애 주입 → 원하는 대응 assert → 복구 주입 → 정상 복귀 assert.** 무한 hang은 Awaitility 타임아웃으로 실패 처리한다.

## 6. 장애 카탈로그와 기대 대응 매트릭스 (초안 — 요구사항명세에서 REQ-ID로 정련)

| # | 장애(주입 수단) | 원하는 대응(assert 대상) |
|---|---|---|
| S1 | DB down — proxy disable | 빠른 실패(예: 503/degraded), 무한 hang 없음, 스레드풀 미고갈 |
| S2 | DB 지연 +Nms — latency toxic | 쿼리/요청 타임아웃으로 빠른 실패, 응답시간 상한 준수 |
| S3 | 커넥션 중간 리셋 — reset_peer toxic | 깔끔한 에러 또는 안전한 재시도, 상태 오염/중복 없음 |
| S4 | 커넥션풀 고갈 — latency + 동시요청 | 유계 대기 후 503, 무한 대기 없음, 회복 |
| S5 | 일시 장애 후 복구 — disable→enable | 자동 재접속, 풀 회복, 정상 응답 복귀 |
| S6 | 행 락 대기/데드락 — side JDBC SQL | 락/statement 타임아웃, 적절한 에러, 데이터 무결성 |

- 각 시나리오는 **서비스별로** 적용 가능성을 판정한다(예: 읽기 전용 엔드포인트엔 S3 쓰기 오염 무의미). 요구사항명세의 추적 매트릭스에서 서비스×시나리오 셀 단위로 REQ-ID를 부여한다.

## 7. assertion 전략 — "문제점 드러내기"

- 모든 서비스 테스트는 **원하는 복원력 행동**을 assert한다. 대응이 없으면 **red**가 되고, 이 red가 산출물이다(제거하거나 완화하지 않는다 — outer 루프의 정상적 red).
- 따라서 **대상 서비스 테스트의 red는 "실패"가 아니라 발견**이다. green 회귀 게이트를 대상 서비스 테스트에 그대로 적용하지 않는다.
- 대신 **하니스 자체의 정확성**을 별도 self-test(`@Tag("HarnessSelfTest")`)로 검증한다: 장애가 실제로 주입되는가(주입 시 DB 접근이 실제로 실패/지연하는가), 복구가 실제로 감지되는가. **이 self-test는 100% green이어야 한다** — 하니스가 거짓 red/green을 내지 않음을 보장.
- 산출물: 실행 결과에서 서비스×시나리오의 pass(대응 있음)/red(대응 미비)를 모은 **복원력 격차 리포트**(`docs/`).

## 8. E2E/수용 테스트 명세 (dev-workflow 요구)

이 프로젝트에서 **E2E(최고 실현 수준)의 outer 루프 = out-of-process 블랙박스 카오스 시나리오 테스트** 자체다. 각 시나리오는 실제 서비스 컨테이너를 HTTP로 구동하며 검증한다.

- 수용 기준(Definition of Done):
  1. 6개 대상 서비스 각각에 대해, 적용 가능한 S1~S6 시나리오가 **하니스에서 실행 가능**(컨테이너 기동·장애 주입·구동·판정이 동작)해야 한다.
  2. **하니스 self-test 100% green**(장애 주입/복구 감지의 정확성).
  3. 각 서비스×시나리오의 pass/red가 **복원력 격차 리포트로 산출**되어야 한다.
  4. 결정성: 동일 커밋에서 반복 실행 시 pass/red 판정이 **재현**되어야 한다(플래키 아님).
- 요구사항명세(`requirements-spec`)가 이 수용 기준을 REQ-ID + Given-When-Then으로 원자화하고, 각 테스트는 `@DisplayName`에 REQ-ID를 참조한다.

## 9. 결정성 보장

- Testcontainers가 컨테이너 이미지·수명을 고정 → 외부 상태 의존 제거.
- 장애 주입/복구는 **코드로 명시적 on/off**(Toxiproxy API, side JDBC 트랜잭션) → 타이밍 레이스 최소화.
- 시간 의존은 Awaitility의 명시적 폴링/타임아웃으로 표현(sleep 금지).
- SQL 병리는 side 커넥션이 **명시적으로 락을 잡고 해제**하는 결정적 순서로 구성.

## 10. 리스크와 대응

| 리스크 | 대응 |
|---|---|
| 6개 서비스 Docker 이미지 빌드·기동 시간/실패 | **Phase 0 스파이크**: 서비스 1개(예: diary=PG, 보조의존 없음)로 이미지 빌드→Toxiproxy 배선→S1 1개 시나리오 end-to-end를 먼저 못 박는다. 실패 시 in-process 폴백을 재논의. |
| DB 호스트 하드코딩으로 Toxiproxy 우회 불가 | `SPRING_DATASOURCE_URL` env 오버라이드(relaxed binding)로 검증. Phase 0에서 확인. |
| 보조 의존성(Redis/diary) 미제공 시 서비스 부팅 실패 | 보조 의존성을 healthy 컨테이너로 제공(장애 미주입). mindgraph의 diary는 실제 컨테이너 또는 스텁. |
| 대상 테스트 red를 CI가 "빌드 실패"로 처리 | 대상 테스트와 하니스 self-test를 **태그로 분리**. 게이트는 self-test green에만 적용. |
| 이미지 태그/버전 드리프트 | 이미지 참조를 Dockerfile 빌드로 고정(재현). |

## 11. 산출물과 디렉터리 구조

```
spring-db-chaos-tests/
├─ build.gradle / settings.gradle    # Java 21, JUnit5, Testcontainers(mysql/postgresql/toxiproxy),
│                                     #   REST Assured, Awaitility, AssertJ (blackbox 하니스 컨벤션 계승)
├─ docs/
│  ├─ superpowers/specs/…-design.md  # 본 문서
│  ├─ superpowers/requirements/…     # 요구사항명세(다음 단계)
│  ├─ db-chaos-guide.md              # 보강 MD: Spring DB 장애 카오스 테스트 레퍼런스(한국어)
│  └─ resilience-gap-report.md       # 산출물: 서비스별 복원력 격차
└─ src/test/java/com/chaos/
   ├─ support/{ChaosTarget,ChaosStack,Faults,DbChaos}.java
   ├─ selftest/HarnessSelfTest.java
   └─ {Petclinic,AuthUser,Community,Analytics,Mindgraph,Diary}DbChaosTest.java
```

산출 문서(보강 MD, 격차 리포트)는 한국어로 작성하고 Google Drive `Markdown/spring-db-chaos-tests/` + Evernote에 업로드한다.

## 12. 완료 정의 (요약)

- 하니스가 6개 서비스에 대해 시나리오를 실행 가능(§8-1).
- 하니스 self-test 100% green(§8-2).
- 복원력 격차 리포트 산출(§8-3).
- 결정성 재현(§8-4).
- 보강 MD 문서 작성·업로드.
