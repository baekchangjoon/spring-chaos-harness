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
| `config/compare-petclinic.yaml` | 도구 비교(petclinic × 주입기 7종). 결과는 비교 셀 저장소에만 쌓인다 |
| `config/compare-authuser-local.yaml` | 도구 비교 보조(auth-user, 네트워크 계층 도구만). 로컬 전용 |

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
  `repeat: { S2: 3 }`은 시나리오를 여러 번 돌립니다(1~5회, 비교 셀 저장소 설정에서만).
- **report**(선택): `{ cellStore, gapReport, keepJournals }`. 생략하면 `docs/reports/gap-cells.json`에 쌓고 gap
  리포트를 렌더링합니다. 비교 설정은 `docs/reports/compare-cells.json`에 쌓고 gap 리포트·기준선을 건드리지 않습니다.
- **variants**(대상, 선택): 앱 소스를 바꾸지 않고 빌드 산출물에 도구를 덧붙인 변형 이미지(예: `cm4sb`, `cbjvm`).
  이미지 이름은 기본 이미지 저장소 뒤에 `-<변형>`이 붙습니다(`chaos-petclinic-cm4sb:local`).

## 주입기

| 주입기 | 방식 | 지원 장애 |
|---|---|---|
| `toxiproxy` | 스택의 Toxiproxy 프록시에 toxic 을 걸고 뗀다 | 연결 거부, 블랙홀(연결은 되나 무응답), 지연, 리셋, 타임아웃, 대역폭 제한 |
| `command` | 설정에 적은 명령을 실행한다 | 설정에 적은 것만. 예: `docker-pause`(DB 컨테이너 pause = 블랙홀) |

도구 비교용 command 주입기 5종(`netem`, `pumba`, `chaosblade-net`, `chaosblade-jvm`, `cm4sb`)은
`config/compare-petclinic.yaml`에 있고, 실제 명령은 `scripts/injectors/*.sh` 어댑터가 실행합니다.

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

- **필수 필드**: `injectionPoint`(NETWORK_PROXY · CONTAINER_NETNS · IN_PROCESS · CONTAINER_RUNTIME · HOST),
  `unit`(장애를 거는 단위 설명), `verifyMode`(`independent` = 도구 밖에서 상태 조회, `self-reported` = 도구 응답).
  모든 장애 종류(`CALL_ERROR` 포함)를 적어야 합니다. 2단계 이전 설정은 이 필드들을 더해야 로드됩니다.
- **선택 필드**: `selfTest: service`(서비스 변수를 쓰는 주입기, 서비스 스택 self-test 대상), `selfTestTarget`,
  `service: { imageVariant, env }`(서비스를 변형 이미지·추가 env 로 띄움, env 값에는 `${chaos.target.profile}`만),
  `prepare`·`cleanup: { scope: stack | dependency, argv }`(스택 기동 후 1회·종료 시 실행), `hookTimeoutSeconds`(기본 120),
  `tool`·`toolVersion`(비교 매트릭스 표기), 장애별 `verifyCleanExpect`(원복 후 status 가 문자 그대로 이 값이어야 깨끗함).
- 지원하지 않는 장애는 리포트에 `N/S`로 남습니다. 조용히 빠지지 않습니다.
- 리포트의 주입기 열에는 설정한 주입기 외에 두 이름이 더 나옵니다. `jdbc-side`는 S6(테이블 락)에서 하니스가 DB에
  직접 접속해 락을 거는 경우이고, `docker-api`는 INSTANCE 시나리오에서 Docker API로 컨테이너를 멈추거나 자원을
  조이는 경우입니다. 둘 다 설정으로 바꾸는 주입기가 아니라 하니스에 내장된 수단입니다.
- `verify`가 있으면 주입 직후와 원복 후 상태를 확인합니다. 원복이 확인되지 않으면 그 실행 단위의 남은
  시나리오는 `INVALID`로 기록되고 실행하지 않습니다.

> **신뢰 경계**: command 주입기는 설정 파일에 적힌 명령을 그대로 실행합니다. 설정 파일은 이 하니스를 쓰는
> 사람(로컬·CI)만 편집할 수 있는 신뢰 경계 안에 두어야 합니다. 명령은 쉘을 거치지 않는 **argv 배열**로 실행되고,
> 치환은 허용된 `${chaos.*}` 변수(`dep.container`, `dep.host`, `dep.port`, `service.container`, `service.port`,
> `fault.ms`, `fault.kbps`, `run.id`, `stack.id`)만 받습니다. 쉘이 꼭 필요하면 `["sh", "-c", "…"]`를 명시합니다.
> argv 첫 요소가 `scripts/…`처럼 `/`를 포함한 상대경로면 이 저장소 루트 기준으로 실행합니다.
> 비교용 어댑터는 컨테이너 netns 진입(`NET_ADMIN`)과 docker.sock 접근(Pumba)을 씁니다 — 호스트 root 수준 권한이므로
> 공유 러너에서 돌리지 않습니다.

## 시나리오

| ID | 장애 | 도메인 | 최소 합격 / 이상적 대응 |
|---|---|---|---|
| S0 | 장애 없음(판정 요청 1회, 비교 설정 전용) | DB | 유한 시간 내 응답 / 500 미만 |
| S1 | 연결 거부 | DB·Kafka·Redis | 유한 시간 내 응답 / 503 |
| S1b | 블랙홀(연결은 되나 무응답) | DB·Kafka·Redis | 유한 시간 내 응답 / 503 |
| S2 | 지연 +3초 | DB·Kafka·Redis | 유한 시간 내 응답 / 5xx 빠른 실패 |
| S3 | 연결 리셋 | DB·Kafka·Redis | 유한 시간 내 응답 / 500 미만 |
| S4 | 커넥션 풀 고갈(지연 2초 + 동시 15요청) | DB | 전부 응답 / 최대 15초 미만 |
| S5 | 장애 후 복구 | DB·Kafka·Redis | 30초 내 정상 복귀 |
| S6 | 테이블 락 | DB(`lockTable` 있는 대상) | 유한 시간 내 응답 / 5xx |
| S7 | 의존성 호출 예외(앱 내부 도구만, 비교 설정 전용) | DB | 유한 시간 내 응답 / 503 |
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

## 도구 비교 실행

단독 호스트 장애주입 도구를 petclinic 의 DB 경로(7종)와 서비스 컨테이너 자원(CPU·메모리, 4종)에 같은 시나리오로
돌립니다. 결과 해석과 비공개 대상(community, analytics, auth-user) 로컬 실행 절차는
[docs/tool-comparison/](docs/tool-comparison/README.md)에 있습니다.

```bash
./gradlew fetchTools buildImages -Pchaos.config=config/compare-petclinic.yaml   # 도구 받기 + 기본·변형 이미지
./gradlew serviceSelfTest -Pchaos.config=config/compare-petclinic.yaml -Pchaos.strictImages=true
scripts/verify-no-leaks.sh --all-labels --tc-image --stress-image
./gradlew compareReport -Pchaos.config=config/compare-petclinic.yaml -Pchaos.strictImages=true
scripts/verify-no-leaks.sh --all-labels --tc-image --stress-image
```

- `compareReport`는 `fetchTools → chaosReport → verifyReport → renderComparison`입니다. `-Pchaos.config`가 없으면
  아무것도 실행하지 않고 멈춥니다. 결과는 `docs/reports/compare-cells.json`, `docs/reports/ctk-results.json`,
  `docs/tool-comparison/matrix.md`(생성물)이고 gap 리포트·기준선·저널 요약은 바뀌지 않습니다.
- 변형 이미지는 기본 이미지 ID 를 라벨로 기억합니다. 다른 설정으로 `buildImages`를 돌려 기본 이미지가 다시
  만들어지면 변형이 stale 이 되므로, 비교 전에는 항상 비교 설정으로 `buildImages`를 돌립니다.
- `serviceSelfTest`는 `selfTest: service` 주입기(의존성 장애)와 `selfTest: resource` 주입기(자원 장애)가 실제 서비스
  스택에서 장애를 걸고 원복하는지 확인합니다(기본 `test`에는 없음).
- `--stress-image`는 Pumba stress 보조 컨테이너를 호스트 전체에서 찾습니다. 같은 호스트에서 다른 Pumba stress 실험이
  돌고 있으면 빼고 실행합니다.
- 비공개 대상 비교(`config/compare-community.yaml`, `config/compare-analytics.yaml`,
  `config/compare-authuser-local.yaml`)는 tainted 소스가 필요해 로컬에서만 돌립니다.

## 검증 명령

| 명령 | 하는 일 |
|---|---|
| `./gradlew test` | 게이트. 끝나면 `verifyGateCoverage`가 기대 테스트 클래스가 모두 실행됐는지 확인 |
| `./gradlew verifyReport` | 최신 리포트 실행 산출물 검사(계획된 셀 누락, N/S 일치, 근거 형식, 원복 확인, 출처) |
| `./gradlew renderReport` | 저장소에서 리포트와 주입기 저널 요약을 다시 생성 |
| `./gradlew fetchTools` | ChaosBlade tarball(sha256 확인)과 도구 이미지를 받는다(`scripts/tools.lock`) |
| `./gradlew serviceSelfTest` | `selfTest: service`·`selfTest: resource` 주입기의 서비스 스택 self-test |
| `./gradlew compareReport` | 비교 실행(위 절) |
| `./gradlew renderComparison` | 비교 저장소에서 `docs/tool-comparison/matrix.md` 재생성 |
| `scripts/verify-no-leaks.sh` | 이번 빌드가 만든 컨테이너·네트워크·이미지 잔존이 0인지 확인(`--all-labels --tc-image`는 라벨 없는 Pumba tc 보조 컨테이너까지, `--stress-image`는 Pumba stress 보조 컨테이너까지 — 둘 다 호스트 전역 검사) |
| `scripts/verify-build-contracts.sh` | 잘못된 설정 처리, 게이트 커버리지, 이미지 빌드 부분 실패를 Gradle 밖에서 확인(게이트 뒤에 실행) |
| `scripts/build-images.sh [대상…]` | `buildImages` 래퍼(옛 이름 `authuser`도 받음) |

## 이미지 노후 감지

`buildImages`는 이미지에 `org.opencontainers.image.revision`(소스 커밋), `chaos.dirty`, `chaos.ref`,
`chaos.dockerfile.sha` 라벨을 붙입니다. 게이트는 이미지가 현재 소스와 다르면 경고하고,
`-Pchaos.strictImages=true`이면 실패합니다. 추적 파일 변경만 dirty로 봅니다(untracked 파일은 보지 않으므로,
빌드 컨텍스트에 들어가는 untracked 파일의 변화는 감지하지 못합니다).
변형 이미지는 기본 이미지의 출처 라벨을 다시 달고 `chaos.variant`, `chaos.base.id`(기본 이미지 ID)를 더합니다.
기본 이미지가 바뀌면 "기본 이미지 바뀜"으로 stale 입니다. strict 일 때는 스택이 쓰는 이미지를 기동 직전에 검사합니다.

## CI

`.github/workflows/gate.yml`이 push(main)·PR마다 공개 설정으로 이미지 빌드 → 게이트 → 빌드 계약 검증 → 누수
검증을 실행합니다. tainted 게이트는 저장소 시크릿 `TAINTED_READ_TOKEN`이 있을 때만 돌고, 없으면 건너뛴 사실을
job summary에 남깁니다. 리포트 job은 수동 실행(`workflow_dispatch`)이나 PR 라벨 `run-report`로 돕니다.
`.github/workflows/compare.yml`은 도구 비교를 수동 실행·주 1회·PR 라벨 `run-compare`로 돌리고 결과를 아티팩트로 올립니다
(커밋은 로컬 실행에서 합니다).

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
| [도구 비교](docs/tool-comparison/README.md) | 비교 매트릭스·사용 특이 사항·선택 가이드·결정 기록 |
| [2단계 설계](docs/superpowers/specs/2026-11-30-tool-comparison-design.md) · [2단계 요구사항명세](docs/superpowers/requirements/2026-11-30-tool-comparison-requirements.md) | 도구 비교 확장, REQ-065~106 |
| [최초 설계](docs/superpowers/specs/2026-07-20-spring-chaos-harness-design.md) · [최초 요구사항](docs/superpowers/requirements/2026-07-20-spring-chaos-harness-requirements.md) | 2026-07 하니스 |
| [복원력 격차 리포트](docs/resilience-gap-report.md) | 산출물 |

## 라이선스

내부 테스트베드용 개인 프로젝트입니다.
