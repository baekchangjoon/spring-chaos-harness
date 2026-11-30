# Spring 서비스 DB 장애 대응 카오스 테스트 가이드

> 목적: DB 장애 상황을 **결정적으로 주입**해, 구현한 서비스가 상황에 맞게 대응하는지(그리고 어디가 미비한지) 드러낸다.
> 이 문서는 개념·도구·방법을 담은 레퍼런스이며, 실제 하니스 설계는 [설계문서](superpowers/specs/2026-07-20-spring-chaos-harness-design.md)·[요구사항명세](superpowers/requirements/2026-07-20-spring-chaos-harness-requirements.md)를 따른다.

## 1. 관점: DB가 아니라 "서비스"가 테스트 대상

카오스 테스트의 목적은 DB를 망가뜨리는 것이 아니라, **서비스가 의존성 장애에 어떻게 반응하는지**를 검증하는 것이다.

- **SUT(테스트 대상)** = 여러분이 만든 서비스.
- **장애 주입 지점** = DB(및 네트워크 경로).
- **검증 대상** = 서비스의 대응 행동: 타임아웃, 재시도, 서킷브레이커, 폴백, graceful degradation, 자동 재접속, 데이터 무결성.

카오스는 복원력 구현을 **대체하지 않는다**. 서킷브레이커·타임아웃·폴백이 없는 서비스에 카오스를 돌리면 그냥 죽는 걸 확인할 뿐이다. 순서는 **복원력 패턴 구현 → 카오스로 검증**이다. (단, 본 프로젝트처럼 "미비점을 드러내는 것"이 목적이면, 대응이 없어 red가 되는 것 자체가 산출물이다.)

## 2. "상황에 맞는 대응"의 정의 (성공 기준)

주입 전에 각 장애마다 **기대 대응 = assertion**을 명시해야 한다. 대상 서비스에 복원력 매핑이 거의 없는 현실을 감안해, 신호를 두 단계로 나눈다.

| 장애 | 최소 합격 신호(반드시) | 이상적 신호(있으면 우수) |
|---|---|---|
| DB 응답 지연 | 요청이 상한 시간 내 종료(무한 hang 없음) | 쿼리/요청 타임아웃으로 빠른 실패 |
| DB 다운 | 유한 시간 내 응답, 스레드풀 미고갈 | 503/degraded 폴백 |
| 커넥션 끊김/리셋 | 깔끔한 에러, 상태 오염 없음 | 안전한 재시도 후 성공 |
| 커넥션풀 고갈 | 무한 대기 없음, 회복 | 유계 대기 후 503 |
| 일시 장애 후 복구 | 복구 후 정상 응답 | 수동 개입 없이 자동 재접속 |
| 락/데드락 | 유한 시간 내 종료, 무결성 유지 | 락/statement 타임아웃, 적절한 에러 |

## 3. 복원력 패턴 (검증의 대상이자 구현)

카오스 테스트는 결국 아래 패턴이 실제로 동작하는지 확인하는 것이다. Spring Boot에서는 주로 **Resilience4j**로 구현한다.

- **CircuitBreaker** — 연속 실패 시 open → 폴백. DB 다운 시 폭주 방지.
- **Retry** — 일시적 오류에 백오프 재시도. 단 무한/공격적 재시도 금지(멱등성 주의).
- **TimeLimiter** — 느린 의존성에 상한. 스레드 점유 방지.
- **Bulkhead** — 격벽으로 한 의존성 장애가 전체 스레드/커넥션을 삼키지 않게.
- **커넥션풀(HikariCP)** — `connection-timeout`, `maximum-pool-size`, `validation`으로 고갈·좀비 커넥션 대응.

## 4. 장애 주입 계층별 도구

| 계층 | 도구 | 무엇을 주입 |
|---|---|---|
| 서비스 내부(빈) | **Chaos Monkey for Spring Boot** | `@Service`/`@Repository`에 지연·예외·앱 kill 주입 |
| 의존성 경계(네트워크) | **Toxiproxy** | 서비스↔DB 사이 지연·끊김·리셋·대역폭 제한 |
| 외부 HTTP 의존성 | **WireMock** | 5xx·지연·malformed 응답 스텁 |
| DB 자체(SQL 병리) | **noisia**(PG), **Aurora fault injection queries**(Aurora) | 락·데드락·bloat·temp-file·커넥션 포화 |
| 인프라(노드/네트워크) | **Chaos Mesh / LitmusChaos / Pumba** | Pod kill, 네트워크 파티션, IO/Stress |

**본 하니스의 선택**: 결정성과 격리를 위해 **Testcontainers(컨테이너 수명 소유) + Toxiproxy(네트워크 장애) + side JDBC(SQL 병리, noisia식)** 조합을 out-of-process 블랙박스로 구동한다.

## 5. 결정적 카오스 통합 테스트 방법

일회성 수동 게임데이는 재현이 안 돼 회귀를 못 잡는다. **결정적(deterministic)** 으로 만들어야 회귀 스위트가 된다.

```
[JUnit5 test] --HTTP--> [service container] --JDBC--> [Toxiproxy] --> [MySQL/PG container]
                              |                            ^
              (Redis/Kafka/diary aux: healthy)   toxic on/off (down/latency/reset/limit)
                                                           |
                        [side JDBC connection] --SQL 병리(락/데드락/temp-file)--> [동일 DB]
```

결정성 확보 원칙:
- Testcontainers가 이미지·수명을 고정 → 외부 상태 의존 제거.
- 장애 주입/복구는 **코드로 명시적 on/off**(Toxiproxy API, side JDBC 트랜잭션).
- 시간 의존은 `sleep` 금지, **Awaitility**의 명시적 폴링/타임아웃으로.
- SQL 병리는 side 커넥션이 명시적으로 락을 잡고 해제하는 순서(begin → SUT 호출 → assert → rollback).
- 타이밍 민감 시나리오(풀 고갈·락 경합)는 고정 스레드 수·락 보유 순서를 규정하고, 흔들리면 `@Tag("Quarantine")`로 격리.

핵심 함정 회피:
- **DB를 유일한 독립변수로 격리**: Redis·Kafka·sibling 서비스 등 보조 의존성은 healthy하게 제공(장애 미주입). 특히 Kafka를 안 주면 Actuator `KafkaHealthIndicator`가 `/actuator/health`를 DOWN으로 만들어, DB 장애 주입 전에 readiness가 깨진다.
- **DB 호스트가 하드코딩된 프로파일**: `SPRING_DATASOURCE_URL/USERNAME/PASSWORD` env 오버라이드(OS env > profile 파일)로 Toxiproxy 경유하게 배선.
- **red = 실패 아님**: 대상 서비스 테스트의 red는 "발견(격차)"이다. CI 게이트는 하니스 self-test에만 적용하고, red-by-design 시나리오는 별도 non-gating task로 실행한다.
- **정상상태 실패 ≠ 격차 red**: baseline(정상상태) 확립 실패는 배선 버그이므로 Assumption/하드실패로 분리해 격차 리포트에서 제외한다.

## 6. 장애 시나리오 카탈로그 (S1~S6)

| # | 장애(주입 수단) | 검증 |
|---|---|---|
| S1 | DB down — Toxiproxy proxy disable | §2 "DB 다운" 신호 |
| S2 | DB 지연 +Nms — latency toxic | §2 "DB 응답 지연" 신호 |
| S3 | 커넥션 중간 리셋 — reset_peer toxic | §2 "커넥션 끊김/리셋" 신호 |
| S4 | 커넥션풀 고갈 — latency + 동시요청(HikariCP 기본 풀 10 기준) | §2 "커넥션풀 고갈" 신호 |
| S5 | 일시 장애 후 복구 — disable→enable | §2 "일시 장애 후 복구" 신호 |
| S6 | 행 락 대기/데드락 — side JDBC(PG: 락·데드락·temp-file, MySQL: 락·데드락) | §2 "락/데드락" 신호 |

## 7. 대상 서비스 지형 (이 테스트베드)

| 서비스 | DB | 보조 의존성(healthy) | 이미지 |
|---|---|---|---|
| spring-petclinic | MySQL/PG/H2(프로파일) | 없음 | jar + `docker/petclinic/Dockerfile` |
| tainted-spring-auth-user | MySQL | Redis | Dockerfile |
| tainted-spring-community | MySQL | Kafka | Dockerfile |
| tainted-spring-analytics | PostgreSQL | Kafka | Dockerfile |
| tainted-spring-mindgraph | PostgreSQL | Redis, Kafka, diary(HTTP) | Dockerfile |
| tainted-spring-diary | PostgreSQL | Kafka | Dockerfile |

> analytics·mindgraph는 HTTP write 경로가 없고 Kafka 소비로 DB를 쓰므로, 정상상태 확립·쓰기 시나리오는 Kafka publish 또는 side-JDBC seed로 자극한다.

## 8. 다른 DB의 유사 도구 (참고)

- **PostgreSQL**: [noisia](https://github.com/lesovsky/noisia) — 유해 워크로드 생성기(idle txn·rollback·deadlock·temp-file·wal-flood·bloat·커넥션 포화 등). 프로덕션 절대 금지, 격리 환경 전용.
- **Amazon Aurora(MySQL·PostgreSQL)**: [fault injection queries](https://docs.aws.amazon.com/AmazonRDS/latest/AuroraUserGuide/AuroraMySQL.Managing.FaultInjectionQueries.html) — `ALTER SYSTEM CRASH`, `ALTER SYSTEM SIMULATE … DISK FAILURE` 등 SQL로 장애 주입. + AWS FIS로 오케스트레이션.
- **오픈소스 MySQL/MariaDB**: noisia 동급의 SQL 유해 워크로드 생성기는 사실상 부재. 인프라 계층(Chaos Mesh/Toxiproxy) + 부하(sysbench) + 직접 SQL 시나리오 조합으로 대체.

## 9. 이 하니스 사용법 (구현 후)

```bash
# 전제: 로컬 Docker 실행 중, JDK 21
# 게이트(하니스 정확성 + 정상상태 확립)만 — CI 게이트 대상
./gradlew test            # HarnessSelfTest + Precondition + Unit 태그

# 복원력 격차 리포트 산출 — non-gating
./gradlew chaosReport verifyReport   # 시나리오 실행 → docs/resilience-gap-report.md, 산출물 검사
```

## 10. 참고 자료

- noisia: https://github.com/lesovsky/noisia
- Toxiproxy: https://github.com/Shopify/toxiproxy
- Testcontainers Toxiproxy module: https://java.testcontainers.org/modules/toxiproxy/
- Chaos Monkey for Spring Boot: https://codecentric.github.io/chaos-monkey-spring-boot/
- Resilience4j: https://resilience4j.readme.io/
- Aurora fault injection queries: https://docs.aws.amazon.com/AmazonRDS/latest/AuroraUserGuide/AuroraMySQL.Managing.FaultInjectionQueries.html
