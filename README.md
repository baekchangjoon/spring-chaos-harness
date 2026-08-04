# spring-chaos-harness

Spring Boot 서비스가 **인프라 장애 상황에서 실제로 어떻게 대응하는지**를 결정적(deterministic)으로
검증하는 out-of-process 블랙박스 카오스 테스트 하니스입니다.

테스트 대상은 DB가 아니라 **서비스**입니다. DB·Kafka·Redis 같은 의존성은 장애를 주입하는 지점이고,
검증하는 것은 서비스의 대응 행동(타임아웃·빠른 실패·폴백·재접속·데이터 무결성)입니다.
대응이 미비하면 테스트가 red가 되고, 그 red 목록이 산출물인 **복원력 격차 리포트**가 됩니다.

## 무엇을 하는가

Testcontainers가 `대상 서비스 + DB + Toxiproxy + 보조 의존성(Kafka/Redis)`을 직접 띄우고,
Toxiproxy로 네트워크 장애를, side JDBC로 SQL 병리를 주입한 뒤 HTTP로 서비스를 구동해
관측된 대응을 판정합니다.

```
[JUnit5 test] --HTTP--> [service container] --JDBC--> [Toxiproxy] --> [MySQL/PG container]
                              |                            ^
              (Redis/Kafka: healthy 제공)      toxic on/off (down/latency/reset/timeout/bandwidth)
                                                           |
                        [side JDBC connection] --SQL 병리(락/데드락/temp-file)--> [동일 DB]
```

## 현재 검증 범위

**대상 서비스 6개** — spring-petclinic, tainted-spring-{diary, analytics, mindgraph, auth-user, community}

**장애 도메인 4종** — 모든 의존성 트래픽이 Toxiproxy를 경유하므로 같은 장애를 어디에나 건다.

| 도메인 | 대상 | 시나리오 |
|---|---|---|
| **DB** | 6개 서비스 | S1 down · S2 지연+3s · S3 리셋 · S4 커넥션풀 고갈(동시 15req) · S5 복구 |
| **KAFKA** | Kafka 의존 4개 | S1 · S2 · S3 · S5 + **K1 소비체인 · K2 장애 후 따라잡기**(analytics) |
| **REDIS** | Redis 의존 2개 | S1 · S2 · S3 · S5 |
| **INSTANCE** | 대표 3개 | I1 freeze(SIGSTOP) · I2 kill+restart · I3 CPU 5% 스로틀 · I4 메모리 96MB 압박 |

`INSTANCE`는 EC2 인스턴스 장애의 **컨테이너 레벨 근사**입니다(cgroup CPU 쿼터·메모리 상한 조작).
프로세스 프리즈·급사·재기동·자원 압박은 재현하지만 AZ 단절이나 EBS 성능 저하는 재현하지
못합니다(그 수준은 AWS FIS 영역, 범위 밖).

`KAFKA` 의 K1/K2 는 HTTP 읽기 경로가 아니라 **실제 소비 파이프라인**(publish → 소비 → 집계 조회)을
태워서, 브로커 장애 중 발행분이 복구 후 따라잡히는지(유실 vs 재개)를 관측합니다.

**SQL 병리**(noisia식) — PostgreSQL: 행 락·데드락·temp-file / MySQL: 행 락·데드락

**하니스 자체 정확성 self-test** — 네트워크 토식 5종(down/latency/reset/timeout/bandwidth),
SQL 병리(PG: 락·데드락·temp-file / MySQL: 락·데드락), 복구 감지, 결정성(2회 재현),
태그 분리 계약, 컨테이너 누수 0.

## 요구 사항

- **JDK 21**
- **Docker** (Docker Desktop 29.x에서 확인)
- **대상 서비스 소스** — 이 하니스는 대상 서비스를 컨테이너로 직접 띄우므로, 각 서비스 레포가
  **이 저장소와 같은 부모 디렉터리(sibling)** 에 있어야 합니다.

```
<workspace>/
├── spring-chaos-harness/     ← 이 저장소
├── spring-petclinic/         ← https://github.com/spring-projects/spring-petclinic
├── tainted-spring-diary/
├── tainted-spring-analytics/
├── tainted-spring-mindgraph/
├── tainted-spring-auth-user/
└── tainted-spring-community/
```

petclinic이 다른 곳에 있으면 `PETCLINIC_DIR` 로 지정합니다.
대상 서비스 일부만 있어도 됩니다 — 빌드 스크립트가 없는 서비스는 건너뜁니다(해당 서비스 테스트만 실패).

## 실행

```bash
# 1) 대상 서비스 이미지 빌드 (최초 1회, 전체 또는 일부)
./scripts/build-images.sh                 # 6개 전부
./scripts/build-images.sh diary community # 일부만
PETCLINIC_DIR=/path/to/spring-petclinic ./scripts/build-images.sh petclinic

# 2) 게이트 — 하니스 정확성 + 정상상태 확립 (항상 green 이어야 함)
./gradlew test

# 3) 리포트 — 카오스 시나리오 실행 (red 는 발견이지 실패가 아님, non-gating)
./gradlew chaosReport                                       # 전체 도메인
./gradlew chaosReport --tests 'com.chaos.RedisFaultScenarioTest'  # 도메인별로 나눠 실행 가능
# → docs/resilience-gap-report.md 생성(도메인별 실행 시 기존 결과에 누적 병합)
```

이미지 태그는 `Targets.java`의 `image` 값과 일치해야 합니다(`chaos-<서비스>:local`).
petclinic은 `spring-boot:build-image`(buildpacks)가 Boot 4.0.0 플러그인의
`'username' must not be null` 오류로 실패하므로, 스크립트가 **jar를 빌드한 뒤
[docker/petclinic/Dockerfile](docker/petclinic/Dockerfile)로 이미지화**합니다.

## red 는 실패가 아니다

이 프로젝트에서 대상 서비스 시나리오의 **red 는 "복원력 격차 발견"** 입니다. 따라서:

- 기본 `test` 태스크는 **게이트**(`HarnessSelfTest` + `Precondition` 태그)만 실행합니다. 이건 항상 green이어야 합니다 — 하니스가 거짓 red/green을 내지 않음을 보장합니다.
- `chaosReport` 태스크는 **non-gating**(`ignoreFailures = true`)으로 시나리오(`@ChaosScenario`)를 돌려 리포트를 산출합니다.
- 정상상태(baseline) 확립 실패는 배선 버그이므로 `Assumption` 으로 분리해 격차 집계에서 제외합니다.

## 문서

| 문서 | 내용 |
|---|---|
| [db-chaos-guide.md](docs/db-chaos-guide.md) | 개념·도구·결정적 카오스 방법 레퍼런스 |
| [설계](docs/superpowers/specs/2026-07-20-spring-chaos-harness-design.md) | 아키텍처·컴포넌트·장애 카탈로그 |
| [요구사항명세](docs/superpowers/requirements/2026-07-20-spring-chaos-harness-requirements.md) | REQ-ID·수용기준·추적 매트릭스 |
| [구현 계획](docs/superpowers/plans/2026-07-20-spring-chaos-harness.md) | Phase별 작업 |
| [복원력 격차 리포트](docs/resilience-gap-report.md) | 산출물 (서비스 × 시나리오) |

## 환경 주의사항

- **Docker Engine 29**: Testcontainers가 `/v1.32/info` 프로브를 하드코딩하는데 Engine 29의 MinAPIVersion은 1.40이라 400으로 거부됩니다. `build.gradle`이 `-Dapi.version=1.44`를 주입해 우회합니다.
- **Docker Desktop(macOS)**: 소켓이 `~/.docker/run/docker.sock`이라 자동탐지가 실패할 수 있어, 해당 파일이 있으면 `DOCKER_HOST`를 주입합니다.
- **MySQL**: `mysql:9.5`는 데이터 디렉터리 초기화 실패가 관측되어 `mysql:8.0`을 사용합니다.

## 라이선스

내부 테스트베드용 개인 프로젝트입니다.
