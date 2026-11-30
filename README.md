# spring-chaos-harness

Spring Boot 서비스에 인프라 장애를 주입하고, 서비스가 실제로 어떻게 대응하는지를 **같은 시나리오·같은 판정
기준**으로 기록하는 out-of-process 블랙박스 테스트 하니스입니다.

- 테스트 대상은 서비스입니다. DB·Kafka·Redis는 장애를 넣는 지점이고, 판정하는 것은 서비스의 대응(타임아웃·빠른
  실패·폴백·재접속)입니다.
- 장애를 넣는 도구(**주입기**)를 설정으로 바꿀 수 있습니다. 같은 시나리오를 도구만 바꿔 돌려, 도구별로 무엇이
  되고 무엇이 안 되는지를 같은 표에 남깁니다.
- 대응이 미비하면 해당 셀이 `red`가 됩니다. `red`는 테스트 실패가 아니라 **발견된 결함**입니다. 이 하니스는
  결함을 고치지 않습니다.

```
[JUnit 5] ─HTTP─▶ [서비스 컨테이너] ─JDBC/Kafka/Redis─▶ [Toxiproxy] ─▶ [DB / Kafka / Redis]
                         ▲                                  ▲
                 docker pause·cgroup                주입기(toxiproxy·command·…)
```

## 요구 사항

- JDK 21
- Docker (Docker Desktop 29.x에서 확인)
- 대상 서비스 소스. 이 저장소와 **같은 부모 디렉터리(sibling)**에 둡니다.

## 빠른 시작 (공개 대상 petclinic만)

공개 레포만으로 끝까지 돌려보는 경로입니다.

```bash
mkdir chaos-workspace && cd chaos-workspace
git clone https://github.com/baekchangjoon/spring-chaos-harness
git clone https://github.com/baekchangjoon/spring-petclinic
cd spring-chaos-harness

# 1) 대상 이미지 빌드 (설정의 source 를 근거로 빌드하고 출처 라벨을 붙인다)
./gradlew buildImages -Pchaos.config=config/ci-public.yaml

# 2) 게이트 — 하니스 정확성 + 정상상태 확립. 항상 green 이어야 한다 (약 4분)
./gradlew test -Pchaos.config=config/ci-public.yaml

# 3) 리포트 — 장애 시나리오 실행 후 산출물 검사 (약 4분)
./gradlew chaosReport verifyReport -Pchaos.config=config/ci-public.yaml

# 4) 이번 실행이 만든 컨테이너·네트워크·이미지가 남지 않았는지 확인
scripts/verify-no-leaks.sh
```

2·3단계는 진행 중 출력이 적습니다. 첫 실행은 베이스 이미지를 내려받느라 더 오래 걸립니다.

**결과 확인**
- `docs/resilience-gap-report.md` 맨 위 `마지막 실행:` 줄이 이번 실행 ID(`build/chaos/` 아래 가장 최근 디렉터리
  이름)와 같으면 완료입니다. 셀 표에 petclinic 17행이 있고, 3단계는 `verifyReport: OK`로 끝납니다.
- petclinic은 DB 장애에서 응답하지 못하는 결함이 있어 `red`가 여러 개(S1·S1b·S3·S4·S6) 나옵니다. 빌드는
  성공으로 끝나는 것이 정상입니다 — `red`는 테스트 실패가 아니라 발견된 결함입니다.
- 주입기별 주입·복구 소요와 실패 건수는 `docs/injector-journal/<주입기>.md`에, 실행 원자료는
  `build/chaos/<runId>/`에 남습니다.

> **커밋된 리포트를 덮어씁니다.** 저장소에는 6개 대상 전체 실행 결과가 커밋돼 있습니다. 빠른 시작(petclinic만)을
> 돌리면 `docs/reports/gap-cells.json`에 petclinic 셀이 병합되고, `docs/resilience-gap-report.md`와
> `docs/injector-journal/`이 공개 설정 기준으로 다시 만들어집니다(설정에 없는 대상은 "숨긴 셀"로만 셉니다).
> 원래대로 되돌리려면 `git checkout -- docs/`를 실행합니다.

> petclinic 을 다른 위치에 두었다면 `PETCLINIC_DIR=/path/to/spring-petclinic` 을 지정합니다.

## 전체 실행 (비공개 tainted 서비스 포함)

`chaos-harness.yaml`(기본 설정)은 6개 대상(tainted 5개 + petclinic)을 정의합니다. tainted 레포는 비공개라
접근 권한이 있어야 합니다.

```
<workspace>/
├── spring-chaos-harness/
├── spring-petclinic/
├── tainted-spring-diary/      ├── tainted-spring-analytics/   ├── tainted-spring-mindgraph/
├── tainted-spring-auth-user/  └── tainted-spring-community/
```

```bash
./gradlew buildImages -Pchaos.strictImages=true
./gradlew test -Pchaos.strictImages=true
./gradlew chaosReport verifyReport
```

`-Pchaos.config` 를 생략하면 `chaos-harness.yaml` 이 쓰입니다.

## 설정 파일

대상·주입기·실행 범위를 YAML 하나로 정의합니다. Java 코드를 고치지 않고 대상을 추가하거나 뺄 수 있습니다.
아래 예시는 설명을 위해 줄인 것입니다. 실제 파일(`config/ci-public.yaml`)은 주입기 2개와 실행 항목 4개를 씁니다.

| 파일 | 내용 |
|---|---|
| `chaos-harness.yaml` | 6개 대상 전부. 로컬 전체 실행용 |
| `config/ci-public.yaml` | petclinic만. CI 게이트와 빠른 시작용 |

```yaml
version: 1
targets:
  - name: petclinic
    image: chaos-petclinic:local
    port: 8080
    profile: mysql
    health: /actuator/health
    baseline: /owners?lastName=      # 정상상태 확인 경로
    stimulus: /owners?lastName=      # 장애 중 찌르는 경로(DB 를 실제로 건드려야 한다)
    db: { kind: mysql, schema: petclinic, lockTable: owners }
    source:
      dir: "${env:PETCLINIC_DIR:-../spring-petclinic}"
      build: dockerfile:docker/petclinic/Dockerfile
      jarBuild: "./mvnw -q -DskipTests package"
      artifact: "target/spring-petclinic-*.jar"
injectors:
  toxiproxy: { type: toxiproxy }
runs:
  - { targets: [petclinic], injectors: [toxiproxy], domains: [DB] }
```

- **검증**: 알 수 없는 키, 필수 필드 누락, 정의되지 않은 대상·주입기 참조는 모두 오류입니다. 오류 메시지에
  파일 경로와 YAML 위치(예: `targets[0].port`)가 들어갑니다. 설정이 틀리면 `test`·`chaosReport`·`buildImages`가
  실행 전에 멈추고 리포트 파일은 바뀌지 않습니다.
- **경로**: 상대경로는 설정 파일 위치와 무관하게 이 저장소 루트를 기준으로 합니다.
- **치환**: `${env:NAME:-기본값}`은 `source.dir`과 `env` 값에서, `${chaos.dep.container}` 같은 실행 변수는
  command 주입기의 명령에서만 쓸 수 있습니다. `$${`는 `${`를 문자 그대로 씁니다. 그 밖의 중괄호
  (예: `{{.State.Paused}}`)는 그대로 둡니다.
- **runs**: `targets × injectors × domains`(DB·KAFKA·REDIS·INSTANCE)를 실행합니다. `scenarios`로 시나리오를
  고르고, `wiring: { DB: direct }`로 프록시를 거치지 않는 직결 배선을 지정합니다(DB·REDIS만).

## 주입기

| 주입기 | 방식 | 지원 장애 |
|---|---|---|
| `toxiproxy` | 스택의 Toxiproxy 프록시에 toxic 을 걸고 뗀다 | 연결 거부, 블랙홀(연결은 되나 무응답), 지연, 리셋, 타임아웃, 대역폭 제한 |
| `command` | 설정에 적은 명령을 실행한다 | 설정에 적은 것만. 예: `docker-pause`(DB 컨테이너 pause = 블랙홀) |

command 주입기 정의 예:

```yaml
injectors:
  docker-pause:
    type: command
    injectionPoint: CONTAINER_RUNTIME
    unit: "컨테이너 전체 정지(docker pause)"
    verifyMode: independent
    faults:
      DOWN_BLACKHOLE:
        inject:  [docker, pause, "${chaos.dep.container}"]
        recover: [docker, unpause, "${chaos.dep.container}"]
        verify:  [docker, inspect, -f, "{{.State.Paused}}", "${chaos.dep.container}"]
        verifyExpect: "true"
      DOWN_REFUSE: unsupported     # 모든 장애 종류를 명시한다 — 미지원은 unsupported
      LATENCY: unsupported
      RESET: unsupported
      TIMEOUT: unsupported
      BANDWIDTH: unsupported
      CALL_ERROR: unsupported
```

- 지원하지 않는 장애는 리포트에 `N/S`로 남습니다. 조용히 빠지지 않습니다.
- 리포트의 주입기 열에는 설정한 주입기 외에 두 이름이 더 나옵니다. `jdbc-side`는 S6(테이블 락)에서 하니스가 DB에
  직접 접속해 락을 거는 경우이고, `docker-api`는 INSTANCE 시나리오에서 Docker API로 컨테이너를 멈추거나 자원을
  조이는 경우입니다. 둘 다 설정으로 바꾸는 주입기가 아니라 하니스에 내장된 수단입니다.
- `verify`가 있으면 주입 직후와 원복 후 상태를 확인합니다. 원복이 확인되지 않으면 그 실행 단위의 남은
  시나리오는 `INVALID`로 기록되고 실행하지 않습니다.

> **신뢰 경계**: command 주입기는 설정 파일에 적힌 명령을 그대로 실행합니다. 설정 파일은 이 하니스를 쓰는
> 사람(로컬·CI)만 편집할 수 있는 신뢰 경계 안에 두어야 합니다. 명령은 쉘을 거치지 않는 **argv 배열**로 실행되고,
> 치환은 허용된 `${chaos.*}` 변수(`dep.container`, `dep.host`, `dep.port`, `service.container`, `fault.ms`,
> `fault.kbps`, `run.id`)만 받습니다. 쉘이 꼭 필요하면 `["sh", "-c", "…"]`를 명시합니다.

## 시나리오

| ID | 장애 | 도메인 | 최소 합격 / 이상적 대응 |
|---|---|---|---|
| S1 | 연결 거부 | DB·Kafka·Redis | 유한 시간 내 응답 / 503 |
| S1b | 블랙홀(연결은 되나 무응답) | DB·Kafka·Redis | 유한 시간 내 응답 / 503 |
| S2 | 지연 +3초 | DB·Kafka·Redis | 유한 시간 내 응답 / 5xx 빠른 실패 |
| S3 | 연결 리셋 | DB·Kafka·Redis | 유한 시간 내 응답 / 500 미만 |
| S4 | 커넥션 풀 고갈(지연 2초 + 동시 15요청) | DB | 전부 응답 / 최대 15초 미만 |
| S5 | 장애 후 복구 | DB·Kafka·Redis | 30초 내 정상 복귀 |
| S6 | 테이블 락 | DB(`lockTable` 있는 대상) | 유한 시간 내 응답 / 5xx |
| K1·K2 | 소비 체인·장애 후 따라잡기 | Kafka(`kafkaChain` 있는 대상) | 반영됨 / 장애 중 발행분을 복구 후 따라잡음 |
| I1~I4 | 프리즈·급사 후 재기동·CPU 5%·메모리 96MB | INSTANCE | 복구 후 정상 복귀 |

INSTANCE는 EC2 인스턴스 장애를 컨테이너 수준으로 근사한 것입니다. AZ 단절이나 EBS 성능 저하는 재현하지 않습니다.

## 결과 읽기

| verdict | 뜻 |
|---|---|
| `pass` | 최소 합격 신호 충족 |
| `red` | 대응 미비(발견된 결함) |
| `N/S` | 주입기가 그 장애를 지원하지 않음 |
| `N/A` | 대상에 해당 없음(예: `lockTable` 없는 대상의 S6) |
| `INVALID` | 하니스 쪽 문제(주입 실패, 원복 실패, 정상상태 확립 실패)로 판정하지 못함 |

- 셀 원본은 `docs/reports/gap-cells.json`이고, `docs/resilience-gap-report.md`는 거기서 만들어집니다. 직접
  고치지 않습니다. 셀마다 실행 ID·이미지·소스 리비전이 붙습니다.
- 리포트의 "기준선 대비 변화" 절은 2026-08-10 결과(`docs/reports/baseline-2026-08-10.json`)와 셀 단위로
  비교합니다(유지·신규 red·해소·판정 불가·미실행 등). 대상 코드를 고치지 않으므로 같은 결함이 다시 검출되는지가
  여기서 드러납니다.
- 사람이 남길 메모는 `docs/reports/notes.md`에 쓰면 리포트 끝에 붙습니다. 어느 설정으로 렌더링하든 항상 붙습니다.
- `숨긴 셀 n개(설정 외 대상)`는 저장소에는 있지만 이번 설정에 없는 대상의 셀 수입니다(예: 공개 설정으로 렌더링할
  때의 tainted 대상 셀).
- 최소 합격은 "유한 시간 안에 응답했는가"입니다. 그래서 S2(지연 +3초)에서 39초 걸려 200을 받아도 `pass`입니다.
  빨리 실패했는지는 `이상신호` 열이 보여 줍니다.
- 근거의 `30000ms`처럼 딱 떨어지는 값은 프로브 타임아웃(S4는 30초, S1·S3·S6은 15초)에 걸려 응답을 받지 못했다는
  뜻입니다.

## 검증 명령

| 명령 | 하는 일 |
|---|---|
| `./gradlew test` | 게이트. 끝나면 `verifyGateCoverage`가 기대 테스트 클래스가 모두 실행됐는지 확인 |
| `./gradlew verifyReport` | 최신 리포트 실행 산출물 검사(계획된 셀 누락, N/S 일치, 근거 형식, 원복 확인, 출처) |
| `./gradlew renderReport` | 저장소에서 리포트와 주입기 저널 요약을 다시 생성 |
| `scripts/verify-no-leaks.sh` | 이번 빌드가 만든 컨테이너·네트워크·이미지 잔존이 0인지 확인 |
| `scripts/verify-build-contracts.sh` | 잘못된 설정 처리, 게이트 커버리지, 이미지 빌드 부분 실패를 Gradle 밖에서 확인(게이트 뒤에 실행) |
| `scripts/build-images.sh [대상…]` | `buildImages` 래퍼(옛 이름 `authuser`도 받음) |

## 이미지 노후 감지

`buildImages`는 이미지에 `org.opencontainers.image.revision`(소스 커밋), `chaos.dirty`, `chaos.ref`,
`chaos.dockerfile.sha` 라벨을 붙입니다. 게이트는 이미지가 현재 소스와 다르면 경고하고,
`-Pchaos.strictImages=true`이면 실패합니다. 추적 파일 변경만 dirty로 봅니다(untracked 파일은 보지 않으므로,
빌드 컨텍스트에 들어가는 untracked 파일의 변화는 감지하지 못합니다).

## CI

`.github/workflows/gate.yml`이 push(main)·PR마다 공개 설정으로 이미지 빌드 → 게이트 → 빌드 계약 검증 → 누수
검증을 실행합니다. tainted 게이트는 저장소 시크릿 `TAINTED_READ_TOKEN`이 있을 때만 돌고, 없으면 건너뛴 사실을
job summary에 남깁니다. 리포트 job은 수동 실행(`workflow_dispatch`)이나 PR 라벨 `run-report`로 돕니다.

## 환경 주의사항

- **Docker Engine 29**: Testcontainers의 기본 API 버전 프로브가 거부되어 `build.gradle`이 `api.version=1.44`를 지정합니다.
- **Docker Desktop(macOS)**: 소켓이 `~/.docker/run/docker.sock`이면 `DOCKER_HOST`를 자동으로 지정합니다.
- **MySQL**: `mysql:9.5`는 데이터 디렉터리 초기화 실패가 관측되어 `mysql:8.0`을 씁니다.
- **jar 빌드 JDK**: `buildImages`는 jar 선빌드 명령에 Gradle 툴체인 JDK(21)를 `JAVA_HOME`으로 넘깁니다. 셸의
  `JAVA_HOME`이 더 낮은 버전이어도 됩니다.

## 문서

| 문서 | 내용 |
|---|---|
| [db-chaos-guide.md](docs/db-chaos-guide.md) | 개념·도구·결정적 카오스 방법 레퍼런스 |
| [1단계 설계](docs/superpowers/specs/2026-11-30-config-and-injector-spi-design.md) | 설정 파일·주입기 교체 구조·리포트 모델 |
| [1단계 요구사항명세](docs/superpowers/requirements/2026-11-30-config-injector-requirements.md) | REQ-017~064, 추적 매트릭스 |
| [최초 설계](docs/superpowers/specs/2026-07-20-spring-chaos-harness-design.md) · [최초 요구사항](docs/superpowers/requirements/2026-07-20-spring-chaos-harness-requirements.md) | 2026-07 하니스 |
| [복원력 격차 리포트](docs/resilience-gap-report.md) | 산출물 |

## 라이선스

내부 테스트베드용 개인 프로젝트입니다.
