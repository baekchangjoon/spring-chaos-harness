# 2단계 설계 — 단독 호스트 장애주입 도구 실측 비교

> 작성일 2026-11-30 · 개정 1(3벤더 리뷰 반영) · 개정 2(재리뷰 반영, 비교 셀 저장소 분리) · 개정 3(요구사항명세 리뷰 역전파: 비교 검사, 라벨 트리거, 오프라인 fetch 계약 등) · 선행: `2026-11-30-config-and-injector-spi-design.md`(1단계, PR #2 병합 `dd672fe`)
> 사전 검증 기록: `docs/tool-comparison/spike-2026-11-30.md`
> 결정 기록: `docs/tool-comparison/decisions.md`(D-번호. 사용자 지시 "선택과 근거를 남겨라"에 따라 근거·대안·틀렸을 때 비용을 함께 둔다)

## 1. 의도와 이유

도구 하나로 모든 장애 상황을 만들 수 없다. 목적과 상황에 따라 장애주입 도구를 고를 수 있도록 **의사결정 근거 데이터와 사용 경험**을 만든다(사용자, 2026-11-30). 근거는 두 가지다.

1. **같은 대상·같은 시나리오·같은 판정식**으로 각 도구를 실제로 돌린 결과(판정, 응답 상태·시간, 주입·원복 소요, 주입 확인 방식).
2. 도구를 설치하고 쓰는 과정의 **사용 특이 사항**(권한, 버전·아키텍처, 원복 방식, 조용한 실패 등).

비교 대상은 AWS·쿠버네티스에 묶이지 않고 단독 호스트·쉘에서 쓸 수 있는 도구로 한정한다.

## 2. 목표 · 비목표 · 반목표

**목표**
- G1. 1단계 주입기 SPI 위에 새 주입기 5종(`netem`, `pumba`, `chaosblade-net`, `chaosblade-jvm`, `cm4sb`)을 연결하고, 기존 2종(`toxiproxy`, `docker-pause`)과 함께 **비교 주입기 7종**으로 petclinic DB 경로에서 같은 시나리오를 돌린다. 이하 "새 주입기 5종", "비교 주입기 7종"은 이 이름 목록을 가리킨다.
- G2. Chaos Toolkit은 "실험 정의·실행기"로 비교한다. 같은 장애를 Chaos Toolkit 실험으로 돌려 그 결과를 하니스 판정과 나란히 둔다.
- G3. 산출물 3종: 도구 × 장애 × 대상 **실측 매트릭스**(생성물), 도구별 **사용 특이 사항**, **선택 가이드**.
- G4. 경계·흔들림이 관측된 시나리오(S1b, S2, S4)를 3회 반복해, 판정과 응답 상태·시간의 분포를 데이터로 남긴다.

**비목표**
- 대상 서비스의 결함 수정. 검출된 결함은 다음 비교에서도 검출되는지 볼 기준으로 남긴다(사용자 결정).
- INSTANCE 도메인(CPU·메모리·프로세스) 도구 비교(ChaosBlade cpu/mem, stress-ng). 1단계에서 I1~I4는 SPI 밖이다. 3단계로 미룬다(D-9).
- tainted 서비스(Boot 3.4.1)에 앱 내부 도구 적용. 변형 이미지는 petclinic만 만든다(D-6).
- TIMEOUT·BANDWIDTH 어댑터(이 종류를 쓰는 시나리오가 없다).
- 1단계 판정 프로브 타임아웃(S1/S1b/S3 15초, S2 40초, S4 30초) 변경. 기준선 비교를 깨지 않는다(D-15).

**반목표(돌아가도 실패로 보는 것)**
- 파라미터 숫자(예: 3000ms)만 맞추고 "같은 장애"라고 표기하는 것. 주입 단위(패킷/쿼리/메서드 호출)를 함께 드러내지 않으면 데이터가 오도한다.
- 도구가 "success"를 돌려준 것을 주입 확인으로 기록하는 것. 확인 방식을 `independent`(도구 밖에서 상태 조회)와 `self-reported`(도구 자기 보고)로 구분해 기록한다.
- 비교를 위해 대상 앱 소스를 바꾸는 것. 앱 내부 도구는 빌드 산출물에 덧붙이는 변형 이미지로만 넣는다(사용자 결정).
- n=1 셀로 도구 우열을 판단하는 것. 선택 가이드는 n=1 셀을 방향성 근거로만 쓴다.

## 3. 제약

- 호스트: Apple Silicon(arm64) Docker Desktop. CI: GitHub Actions ubuntu-latest(amd64). amd64 동작은 아직 검증되지 않았다 → 구현 첫 태스크가 amd64 CI smoke다(6.11).
- 고정 버전(태그 + spike 때 받은 다이제스트를 `scripts/tools.lock`에 기록): `nicolaka/netshoot:v0.13`, `gaiaadm/pumba:1.6.0`, `ghcr.io/alexei-led/pumba-alpine-nettools`(Pumba `--tc-image`, 다이제스트 고정), ChaosBlade 1.8.2 tarball(linux arm64/amd64, sha256), `chaos-monkey-spring-boot:4.0.0` 외 jar 3개(sha256), `curlimages/curl:8.11.1`, `chaostoolkit/chaostoolkit:1.21.4`.
- 1단계 계약 유지: 셀 키 `injector|wiring|domain|service|scenarioId`, verdict 5종, 기준선 비교, 누수 게이트, 엄격한 설정 검증. 예외는 6.0에 모은다.
- 테스트 자원 정리: 도구 보조 컨테이너는 `test-run=<runId>`와 `chaos.stack=<stackId>` 라벨을 단다. 정리는 이 라벨로 한정한다(무차별 정리 금지).
- command 주입기는 쉘 없이 argv로 실행한다. 여러 단계가 필요한 도구는 레포 안 어댑터 스크립트를 argv로 부른다.

## 4. 사전 검증 결과(요약)

6개 도구 모두 arm64에서 동작을 확인했다. 설계에 영향을 준 관측:

| 관측 | 설계 영향 |
|---|---|
| 같은 3000ms 지연이 네트워크 계층 39~42초, JVM `executeQuery` 39초, CM4SB 3.0초 | 주입 단위를 설정 필수 필드로(6.3), 매트릭스 열 머리에 표기(6.7) |
| 네트워크 계층 S2 관측(39~42초)이 S2 프로브 40초 경계에 걸침 | S2 반복, 경계 표식(6.6) |
| ChaosBlade `mysql delay`가 connector-j 9.5에서 success인데 무효 | 확인 방식 등급(6.3), 일반 `jvm delay`로 메서드 지정(D-14) |
| ChaosBlade JVM은 JDK 런타임 필요 | JDK 변형 이미지 `-cbjvm`, 변형별 무장애 기준 시나리오 S0(6.2) |
| CM4SB 4.0은 PropertiesLauncher + jar 4개로 소스 변경 없이 동작 | 변형 이미지 `-cm4sb` |
| DROP 결과가 30초 500 / 45초 무응답으로 갈림 | 15초 판정에서는 둘 다 RED로 같아진다. 흔들림은 attempts의 상태·시간으로 기록(6.6) |
| iptables는 REFUSE와 RESET을 같은 규칙으로 만든다 | `netem`의 S1·S3에 "동일 규칙" 각주 자동 표기(6.7) |
| Pumba 기본 지터 10ms·20% | `--jitter 0` 명시(D-13) |
| 앱 내부 도구만 만들 수 있는 "호출 예외" 장애가 있다 | `CALL_ERROR`와 S7(6.2) |

## 5. 접근안

| 안 | 내용 | 장점 | 단점 |
|---|---|---|---|
| **A. 계층별 단계 진행(사용자 선택)** | 사전 검증 → 네트워크 계층 → 앱 내부 → Chaos Toolkit → 문서 | 같은 계층끼리 먼저 비교되어 데이터가 빨리 쌓임. 실패 위험이 큰 JVM attach를 먼저 확인 | 전체 결과는 마지막에 나옴 |
| B. 도구별 완결 | 도구 하나씩 끝까지 | 도구별 경험이 깊음 | 앞쪽 데이터가 비교 근거로 약함 |
| C. 넓게 얕게 | 모든 도구를 DB 지연 하나로 먼저 | 초기 전체 그림 | 설치·권한 문제를 한꺼번에 떠안음 |

## 6. 설계

### 6.0 SPI 재검토 결과(1단계 설계의 "2단계 첫 작업")

1단계 설계는 2단계 시작 때 SPI를 재검토하기로 했다. 앱 내부 도구가 "메서드 호출" 단위라 의존성 경로 중심 SPI가 맞는지가 쟁점이었다. 결론은 **SPI 골격(inject/verify/recover, 의존성 단위)을 유지하고 다음만 바꾼다**는 것이다. 근거: 앱 내부 도구도 "DB 의존성 호출에 장애"로 의미를 맞출 수 있고, 차이는 주입 단위 표기로 드러난다.

| 변경 | 내용 | 1단계 계약 영향 |
|---|---|---|
| injectionPoint 설정화 | command 주입기가 `injectionPoint`·`unit`·`verifyMode`를 설정에서 받는다(지금은 CONTAINER_RUNTIME 하드코딩). SPI에 `unit()`·`verifyMode()` 추가, Toxiproxy는 고정값 | 기존 command 설정에 두 필드 추가 필요(D-10과 같은 처리) |
| 서비스 기여 | command 주입기가 `customize()`로 서비스 이미지 변형·env를 기여 | `StackSpec.serviceImageVariant(String)` 추가 |
| 준비·정리 훅 | command 주입기에 `prepare`·`cleanup`(scope: stack|dependency) argv, `StackContext.dependencies()` 추가 | 저널에 `source=prepare|cleanup` 행(소요는 `injectMs` 재사용) |
| 자체 검증 분리 | 서비스 변수를 쓰는 주입기는 infraOnly self-test 대신 서비스 스택 self-test(별도 태그)를 돈다 | **REQ-020 개정**: argv 허용 변수에 `service.port`·`stack.id` 추가, env 전용 컨텍스트(`target.profile`) 추가, "서비스 변수 금지"는 `selfTest: infra` 주입기에 한정(`service.container`·`service.port` 모두 검사). **REQ-024~026 개정**: infra self-test는 `selfTest: infra` 주입기만, FaultKind 7종(CALL_ERROR는 infra 대상 아님) |
| 새 장애 종류 | `CALL_ERROR` | 모든 command 설정에 명시 필요(D-10) |
| 반복 | 셀에 `attempts` | 비교 셀 저장소에만 생긴다. 기존 셀 직렬화 불변(`@JsonInclude(NON_NULL)`) |
| 저널 키 | `JournalEntry`에 `domain`·`wiring`·`attempt` 추가, `ReportVerifier`는 셀 키 전체로 매칭 | **REQ-036/059 개정**: 매칭 키 확장. 기존 행은 새 필드 null로 읽는다 |
| 비교 셀 저장소 | 설정 최상위 `report`로 셀 저장소 경로·gap 리포트 렌더링·저널 사본을 지정 | 루트·공개 설정은 기본값(기존 동작). REQ-022(루트 81셀)는 불변 |

### 6.1 비교 주입기 7종

| 주입기(설정 이름) | 도구 | `injectionPoint` | `unit`(주입 단위) | 지원 FaultKind | 확인 방식 | 배선 | 자체 검증 |
|---|---|---|---|---|---|---|---|
| `toxiproxy` | Toxiproxy 2.11 | NETWORK_PROXY | TCP 스트림(프록시) | 전부(DOWN_REFUSE, DOWN_BLACKHOLE, LATENCY, RESET, TIMEOUT, BANDWIDTH), CALL_ERROR 제외 | independent(프록시 상태) | proxied | infra(기존) |
| `netem` | tc + iptables(netshoot) | CONTAINER_NETNS | 패킷: 지연은 인터페이스 전체 egress, 거부·차단은 의존성 포트 | DOWN_REFUSE, DOWN_BLACKHOLE, LATENCY, RESET | independent(qdisc·iptables 조회) | direct | service |
| `pumba` | Pumba 1.6.0 | CONTAINER_NETNS | 패킷(netem, 인터페이스 전체 egress) | DOWN_BLACKHOLE(loss 100%), LATENCY | independent(netshoot로 qdisc 조회) | direct | service |
| `chaosblade-net` | ChaosBlade 1.8.2 network | CONTAINER_NETNS | 패킷: 지연은 의존성 포트 출발, 차단은 의존성 포트 도착 | DOWN_BLACKHOLE(drop), LATENCY | independent(사이드카에서 qdisc·iptables 조회) | direct | service |
| `chaosblade-jvm` | ChaosBlade 1.8.2 JVM | IN_PROCESS | JDBC 메서드 호출(`ClientPreparedStatement.executeQuery`) | LATENCY, CALL_ERROR(`SQLTransientConnectionException`) | self-reported(`blade status`) | direct | service |
| `cm4sb` | Chaos Monkey for Spring Boot 4.0.0 | IN_PROCESS | Spring `@Repository` 메서드 호출 | LATENCY, CALL_ERROR(`DataAccessResourceFailureException`) | self-reported(actuator, assault 내용까지 비교) | direct | service |
| `docker-pause` | docker CLI(1단계) | CONTAINER_RUNTIME | 컨테이너 전체 정지 | DOWN_BLACKHOLE | independent(`docker inspect`) | 비교 설정은 proxied | infra(기존) |

나머지 종류는 설정에서 `unsupported`로 명시한다. 미지원 셀은 `NS`로 남아 "이 도구로는 이 장애를 못 만든다"는 데이터가 된다.

**netns 계열의 대상 컨테이너(D-1).** `netem`·`pumba`·`chaosblade-net`은 **의존성(DB/Redis) 컨테이너의 netns**에 장애를 건다. 서비스 netns에 걸면 하니스의 HTTP 판정 요청도 같은 인터페이스를 지나 함께 지연된다. 의존성 쪽은 서비스→의존성 경로에만 영향이 가는데, 의존성 인터페이스 전체에 거는 지연(`netem`, `pumba`)은 의존성으로 가는 다른 연결(S6의 하니스 직결 연결 등)에도 영향을 준다. 비교 실행에서는 지연 장애 중 S6를 돌리지 않으므로 판정 오염은 없다. 범위 차이는 `unit` 열에 그대로 적는다. 인터페이스 이름은 스크립트가 컨테이너의 기본 경로 인터페이스(`ip route show default`)로 찾는다.

**예상 NS(의도된 공백).** 비교 설정(6.9)의 시나리오 8종 × 비교 주입기 7종 = 56셀 중 NS는 다음과 같다. S5는 1단계 정의대로 DOWN_REFUSE 고정이라(기준선 호환, D-16) 복구 데이터는 `toxiproxy`·`netem`에만 있다. 나머지 도구의 원복 동작은 저널의 원복 소요·원복 확인(모든 SPI 셀)과 usage-notes로 보완한다.

| 주입기 | NS 시나리오 |
|---|---|
| toxiproxy | S7 |
| netem | S7 |
| pumba | S1, S3, S5, S7 |
| chaosblade-net | S1, S3, S5, S7 |
| chaosblade-jvm | S1, S1b, S3, S5 |
| cm4sb | S1, S1b, S3, S5 |
| docker-pause | S1, S2, S3, S4, S5, S7 |

S0는 주입이 없어 NS가 생기지 않는다. 합계 NS 24셀(43%). 이 공백 자체가 선택 가이드의 근거다("이 도구로는 연결 거부를 만들 수 없다").

### 6.2 새 장애 종류·시나리오 (D-2, D-17)

- `FaultKind.CALL_ERROR`: 의존성 호출이 즉시 예외로 실패한다(연결은 정상). `FaultSpec.callError(dep)` 팩토리.
- `ScenarioId.S7("S7", "S7 call-error", {DB}, CALL_ERROR)`. 판정 `ScenarioJudge.s7` = `s1`과 같은 기준(최소: 유한 시간 응답, 이상: 503). 프로브 타임아웃 15초. `ReportVerifier`의 HTTP 증거 검사 대상에 포함한다.
- `ScenarioId.S0("S0", "S0 no-fault", {DB}, null)`: 주입 없이 판정 요청 1회. 판정 = 유한 시간 응답이면 PASS. 증거에 상태·응답 시간을 남긴다. 목적: 변형 이미지(JDK 런타임, PropertiesLauncher, CM4SB watcher)가 장애 없이도 응답을 바꾸는지 비교(이미지 교란 확인). S0 셀은 저널 행을 만들지 않는다(주입 없음, K1과 같은 규칙). S0는 `ReportVerifier`의 HTTP 증거 형식 검사에 포함한다. `ScenarioRunner.run`은 S0를 `runSpi`로 보내지 않는 분기를 둔다.
- S0·S7은 `ScenarioId.defaults(DB)`에 넣지 **않는다**. `runs[].scenarios`로 명시한 경우만 돈다. 기본에 넣으면 기존 6개 대상에 NS·새 셀이 대량으로 생겨 기준선 비교가 흐려진다.
- 같은 CALL_ERROR라도 도구마다 예외 종류와 발생 계층이 다르다(JDBC 드라이버 예외 vs Spring DAO 예외). `unit` 열에 예외 종류를 적는다.
- 영향받는 코드: `FaultKind`, `FaultSpec`, `ScenarioId`, `ScenarioJudge`, `ScenarioRunner`(switch·spec), `ToxiproxyInjector.supported()`(CALL_ERROR 제외), `RunPlanner`(S0는 viaSpi 아님 → injector 열은 실행 단위 주입기를 그대로 쓴다. 변형 이미지별 S0가 필요하기 때문), `ReportVerifier`, `HarnessSelfTest.spec()`(CALL_ERROR는 infra self-test 대상이 아님).

### 6.3 command 주입기 확장 (D-5)

```yaml
injectors:
  cm4sb:
    type: command
    injectionPoint: IN_PROCESS          # 신규, 필수(InjectionPoint enum)
    unit: "Spring @Repository 메서드 호출; CALL_ERROR=DataAccessResourceFailureException"   # 신규, 필수
    verifyMode: self-reported           # 신규, 필수: independent | self-reported
    selfTest: service                   # 신규, 선택: infra(기본) | service
    service:                            # 신규, 선택: 서비스 컨테이너 기여
      imageVariant: cm4sb
      env:
        SPRING_PROFILES_ACTIVE: "${chaos.target.profile},chaos-monkey"
        CHAOS_MONKEY_ENABLED: "false"
        MANAGEMENT_ENDPOINT_CHAOSMONKEY_ENABLED: "true"
        MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE: "health,chaosmonkey"
        CHAOS_MONKEY_WATCHER_REPOSITORY: "true"
    hookTimeoutSeconds: 120             # 신규, 선택: prepare/cleanup 타임아웃(기본 120)
    selfTestTarget: petclinic           # 신규, 선택: 서비스 self-test 대상(기본: 첫 visibility: public 대상)
    prepare: { scope: stack, argv: […] }        # 신규, 선택: 스택 기동 후. scope = stack | dependency
    cleanup: { scope: stack, argv: […] }        # 신규, 선택: 스택 종료 시
    faults:
      LATENCY:
        inject:  [scripts/injectors/cm4sb.sh, latency, "${chaos.service.container}", "${chaos.service.port}", "${chaos.fault.ms}"]
        recover: [scripts/injectors/cm4sb.sh, recover, "${chaos.service.container}", "${chaos.service.port}"]
        verify:  [scripts/injectors/cm4sb.sh, status, "${chaos.service.container}", "${chaos.service.port}", latency, "${chaos.fault.ms}"]
        verifyExpect: active
      CALL_ERROR: { … }
      DOWN_REFUSE: unsupported
      …
```

- `injectionPoint`·`unit`·`verifyMode`는 command 주입기의 **필수** 필드다. 기존 `docker-pause` 설정(루트, ci-public)에 `injectionPoint: CONTAINER_RUNTIME`, `unit`, `verifyMode: independent`, `CALL_ERROR: unsupported`를 추가한다(D-10). `CommandInjector.injectionPoint()`는 설정값을 반환하고, `InjectorMeta`에 `unit`·`verifyMode`를 더한다.
- `selfTest: service` 주입기는 로드 단계의 infraOnly 변수 검사(`validateForInfraOnly`)에서 빠진다. `selfTest: infra`(기본)인 주입기는 지금처럼 `${chaos.service.*}`를 쓸 수 없다. 서비스 변수를 쓰면서 `selfTest: infra`면 로드 오류.
- `service.imageVariant`: 그 주입기와 짝지어진 실행 단위의 대상이 해당 `variants`를 선언하지 않았으면 **로드 단계 오류**. `CommandInjector.customize()`가 `StackSpec.serviceImageVariant(name)`을 부르고, `ChaosStack`이 `target.variants`에서 이미지 이름을 해석한다. 주입기는 스택당 하나라 기여 충돌은 생기지 않는다.
- `service.env`: 대상 `env`보다 뒤에 적용한다. 값에는 env 전용 치환 컨텍스트(`${chaos.target.profile}`만 허용)를 쓴다. `Substitution`에 세 번째 컨텍스트를 추가한다.
- `prepare`: `onStackStarted`에서 실행한다. 실패해도 예외를 던지지 않고 `prepareFailure()`로 보관하며 스택 기동은 계속된다(ScenarioRunner가 SPI 셀만 INVALID로, S0는 측정). `scope: stack`이면 1회(허용 변수: `service.*`, `run.id`, `stack.id`), `scope: dependency`면 **스택이 가진 의존성(DB/REDIS/KAFKA)마다** 1회(그 의존성의 `vars(dep)` 전부 허용). 용도: `blade prepare jvm` attach(stack), ChaosBlade 사이드카 생성(dependency). 실패하면 그 실행 단위의 SPI 셀은 모두 `INVALID(준비 실패)`. 근거: 첫 주입 소요에 일회성 준비가 섞이면 주입 소요 비교가 오도된다(D-19).
- `cleanup`: `close()`에서 prepare와 같은 `scope` 규칙으로 실행한다(`dependency`면 스택의 의존성 전부). 타임아웃 `hookTimeoutSeconds`, 재시도 1회, 실패는 경고 로그와 저널 행으로 남기고 예외는 던지지 않는다.
- prepare/cleanup 저널 행: `source=prepare|cleanup`, `kind=null`, `scenarioId=null`, `domain`=의존성 범위면 그 도메인, 소요는 `injectMs` 필드. `JournalSummary`와 `ReportVerifier`의 셀 매칭은 `source=report` 행만 쓴다.
- **최종 정리 스윕(순서 고정)**: `ChaosStack.close()`는 ① 주입기 `close()`(cleanup) → ② 스택 컨테이너 ID 수집 → ③ Pumba tc 보조 컨테이너 스윕: `--filter ancestor=<tools.lock의 tc-image>` 중 `NetworkMode`가 ②의 ID(`container:<id>`)인 것만 → ④ `chaos.stack=<stackId>` 라벨 컨테이너 `docker rm -f` → ⑤ 서비스·의존성 close 순서다. `chaos.stack` 라벨은 어댑터가 띄우는 보조 컨테이너에만 단다. CTK 컨테이너(Testcontainers)는 `test-run`만 단다. 스윕은 이미 없는 컨테이너를 무시한다. 스윕 로직은 `HelperSweeper.sweep(stackId, stackContainerIds, tcImage)`로 분리해 테스트에서 이미지를 바꿔 넣을 수 있게 한다. JVM 강제 종료 대비로 `RunContext`가 shutdown hook에서 `test-run=<runId>` + `chaos.helper=true` 라벨 컨테이너를 제거한다. amd64 smoke에서는 Pumba가 tc 보조 컨테이너를 스스로 지웠다(③은 실패 경로 대비).
- 새 치환 변수(argv): `${chaos.service.port}`(대상 컨테이너 포트), `${chaos.stack.id}`(스택 고유 ID, 보조 컨테이너 라벨용). 화이트리스트에 추가한다. `service.*`는 서비스가 있는 스택에서만 값이 있다.
- argv[0]이 `/`를 포함한 상대경로면 하니스 루트(`chaos.root`) 기준으로 절대화한다. JVM 작업 디렉터리에 의존하지 않는다.
- **확인 방식(verifyMode)**: `independent`는 도구 밖 수단으로 장애 상태를 조회한다(qdisc·iptables·프록시·docker inspect). `self-reported`는 도구가 알려주는 상태다. 저널 행과 매트릭스 표 3에 싣는다. `cm4sb` status는 3상태를 출력한다: `active`(enabled이고 assault 내용 `latencyActive`·`latencyRangeStart/End`·`exceptionsActive`가 요청과 같음), `clean`(disabled), `mismatch`(그 밖). 원복 후 self-reported 주입기는 문자 그대로 `clean`이어야 한다. `chaosblade-jvm`은 독립 확인 수단이 없음을 매트릭스에 표기한다.
- 어댑터 출력 규약: verify 스크립트는 `active` 또는 `clean` 한 단어를 출력한다(기존 정확 일치 비교 재사용). inject는 독립 확인 수단이 있으면 `active`를 관측한 뒤 반환한다(상한 20초, 넘으면 실패 종료) — 비동기 도구(Pumba `-d`)에서 직후 verifyActive가 INACTIVE로 나와 INVALID가 되는 일을 막는다.

**영향받는 코드**: `CommandInjectorConfig`·`HookConfig`(신규, scope+argv)(필드 추가), `ConfigLoader`(바인딩·검증), `Substitution`(변수·컨텍스트), `CommandInjector`(injectionPoint, customize, onStackStarted→prepare, close→cleanup, argv 경로), `StackSpec`/`ChaosStack.SpecImpl`(serviceImageVariant), `ChaosStack`(변형 해석, `service` 네트워크 별칭, vars, 스윕), `InjectorMeta`(unit, verifyMode), `Journal.JournalEntry`(domain, wiring, attempt, verifyMode, source 값 prepare/cleanup), `ReportVerifier`(셀 키 매칭), `RunContext`(shutdown hook), `HarnessSelfTest`(selfTest=infra만), 기존 `CommandInjectorTest`·`HarnessConfigTest`.

### 6.4 어댑터 스크립트 (D-5)

`scripts/injectors/<tool>.sh <action> <args…>`. `set -euo pipefail`. 인자는 위치 인자로 받고 따옴표로 감싸 쓴다. 보조 컨테이너에는 `--label test-run=<run> --label chaos.stack=<stack> --label chaos.helper=true`를 단다. 각 스크립트는 그 도구의 사용법 기록을 겸한다.

| 스크립트 | 준비 | 주입 / 원복 | 상태(verify) |
|---|---|---|---|
| `netem.sh` | — | netshoot 일회성 컨테이너(`--net container:<dep> --cap-add NET_ADMIN`). latency=`tc qdisc add dev <if> root netem delay <ms>ms`, refuse·reset=`iptables -I INPUT -p tcp --dport <port> -j REJECT --reject-with tcp-reset`, blackhole=`… -j DROP` / 같은 규칙·qdisc 삭제(없으면 무시) | qdisc·규칙 조회 |
| `pumba.sh` | — | 대상 이름을 `docker inspect -f '{{.Name}}' <id>`로 해석(Pumba는 이름·`re2:` 정규식으로 매칭). `pumba-<stack>-<dep>` 컨테이너를 `-d`로 띄우고 qdisc가 보일 때까지 대기(`netem --duration 10m --tc-image <고정> delay --time <ms> --jitter 0 <dep>`, blackhole=`loss --percent 100`) / `docker stop -t 20`(SIGTERM에 Pumba가 원복) + `rm` | netshoot로 qdisc 조회 |
| `chaosblade-net.sh` | `prepare`: 의존성마다 사이드카 `cb-<stack>-<dep>`(netshoot, `--net container:<dep>`, NET_ADMIN)를 만들고 `docker cp`로 blade 배포. 사이드카는 스택 수명 동안 유지(상태 파일 `chaosblade.dat`이 사이드카 안에 있어 실행끼리 섞이지 않음). 주입 때 사이드카가 없으면 실패 | `blade create network delay --time <ms> --interface <if> --local-port <port>` / `network drop --destination-port <port> --network-traffic in` / 같은 플래그로 destroy | 사이드카에서 qdisc·iptables 직접 조회 |
| `chaosblade-jvm.sh` | `prepare`: `blade prepare jvm --pid 1`(서비스 컨테이너 안, `-cbjvm` 변형에 blade 포함) | `blade create jvm delay --classname com.mysql.cj.jdbc.ClientPreparedStatement --methodname executeQuery --time <ms>` / `jvm throwCustomException --exception java.sql.SQLTransientConnectionException …` / 같은 플래그로 destroy | `blade status --type create`의 Success 실험 존재(self-reported). attach된 agent는 스택 수명 동안 남는다 — 시나리오 사이 상태는 destroy로 지우고, 스택이 끝나면 컨테이너와 함께 사라진다 |
| `cm4sb.sh` | — | `curlimages/curl` 일회성 컨테이너(`--net container:<svc>`)로 actuator 호출. latency=assaults(latency 고정 ms, level 1, exceptions off)+enable, error=assaults(exception, latency off)+enable / disable + assaults 기본값으로 되돌림 | status + assaults 내용 비교 |

ChaosBlade tarball과 도구 이미지는 `scripts/fetch-tools.sh`가 받는다(tarball sha256 확인, 이미지 pull). `TOOLS_LOCK`·`TOOLS_BASE_URL`(`file://` 허용) 재정의를 받아 PR 게이트의 빌드 계약은 네트워크 없이 체크섬 실패·잔존물 0을 확인하고, 실제 다운로드는 비교 job이 한다. 아키텍처는 호스트가 아니라 **Docker 서버 아키텍처**(`docker version -f {{.Server.Arch}}`)로 고른다. Gradle `fetchTools` 태스크로 노출하고, 비교 실행 태스크가 먼저 부른다. 첫 주입이 이미지 pull로 타임아웃 나는 일을 막는다.

### 6.5 변형 이미지 (D-6)

```yaml
- name: petclinic
  image: chaos-petclinic:local
  …
  variants:
    cm4sb: { dockerfile: docker/petclinic-cm4sb/Dockerfile }
    cbjvm: { dockerfile: docker/petclinic-cbjvm/Dockerfile }
```

- 이름: 기본 이미지 저장소 이름에 `-<variant>`(`chaos-petclinic-cm4sb:local`).
- `buildImages`는 기본 이미지 다음에 변형을 만든다. 빌드 인자 `BASE_IMAGE`, 컨텍스트는 Dockerfile 디렉터리.
- 출처 라벨: `ImageBuilder`가 기본 이미지의 `org.opencontainers.image.revision`·`chaos.dirty`·`chaos.ref`를 읽어 변형 빌드에 `--label`로 다시 단다(멀티스테이지 최종 스테이지는 라벨을 상속하지 않기 때문). 추가로 `chaos.variant=<name>`, `chaos.base.id=<기본 이미지 ID>`, `chaos.dockerfile.sha`(변형 Dockerfile).
- 노후 검사 실행 지점: `ServicePreconditionTest`가 기본·변형 모두 검사하고, strict일 때 `serviceSelfTest`·`chaosReport`는 스택이 쓰는 서비스 이미지를 기동 전에 `enforce`한다(현재 `buildImages`는 노후 검사를 하지 않는다).
- 노후 감지(`ImageFreshness`): 변형 이미지 없음 → 기존 "이미지 없음" 사유 재사용, Dockerfile sha 불일치 → 기존 사유 재사용, **`chaos.base.id` ≠ 현재 기본 이미지 ID → 새 사유 "기본 이미지 바뀜"** 1개 추가. `-Pchaos.strictImages`에서 실패.
- `docker/petclinic-cm4sb/Dockerfile`: `FROM ${BASE_IMAGE}`, jar 4개(`chaos-monkey-spring-boot-4.0.0`, `spring-instrument-7.0.1`, `spring-boot-restclient-4.0.0`, `spring-boot-http-client-4.0.0`)를 Maven Central에서 `ADD --checksum=sha256:…`로 `/app/chaos-lib/`에, ENTRYPOINT를 `java -cp app.jar -Dloader.path=/app/chaos-lib org.springframework.boot.loader.launch.PropertiesLauncher`로.
- `docker/petclinic-cbjvm/Dockerfile`: `FROM ${BASE_IMAGE} AS base` → `FROM eclipse-temurin:21-jdk@sha256:<tools.lock 고정>`, `WORKDIR /app`, `COPY --from=base /app/app.jar`, `ARG TARGETARCH`로 tarball URL과 sha256을 고른다(arm64/amd64 두 쌍을 Dockerfile에 고정, `RUN` 단계에서 `sha256sum -c`로 확인 — `ADD --checksum`은 인자별 분기가 어려워서). `/opt/chaosblade`에 풀고 `EXPOSE`·`ENTRYPOINT`를 다시 선언.
- 변형은 petclinic만 선언한다.
- Dockerfile에 적힌 체크섬·다이제스트는 `scripts/tools.lock`과 같아야 한다. 단위 테스트(`ToolsLockTest`)가 확인한다.

### 6.6 반복 측정 (D-8, D-15)

- 설정: `runs[].repeat: { S1b: 3, S2: 3, S4: 3 }`(시나리오 → 횟수, 1~5). 같은 실행 단위로 병합되는 runs 항목끼리는 시나리오별 최댓값을 쓴다. 단위의 시나리오가 아닌 키는 로드 오류.
- 실행: 시도마다 주입 → 판정 → 원복 → 원복 확인 → baseline 복귀를 1단계 규칙대로 한다. 시도 중 abort(원복 실패 등)가 나면 남은 시도는 돌리지 않고, 완료된 시도로 셀을 만든 뒤 1단계 abort 규칙을 따른다.
- 셀: `attempts`·`flaky` 추가(반복 셀에만 직렬화, `@JsonInclude(NON_NULL)`). 시도 항목 스키마는 시나리오 유형별이다.
  - HTTP 단건(S0, S1, S1b, S2, S3, S7): `verdict`, `status`(무응답이면 `TIMEOUT`), `elapsedMs`, `evidence`.
  - S4: `verdict`, `responded`, `total`, `maxMs`, `evidence`.
  - S5: `verdict`, `recovered`, `evidence`.
- 셀 verdict 집계:
  1. 어느 시도든 RED면 **RED**(결함 신호를 숨기지 않는다). 2/3 PASS + 1 RED도 RED다.
  2. RED가 없으면 최빈값, 동률이면 INVALID → NS → NA → PASS 순.
  3. 셀의 `minMet`·`idealMet`·`evidence`는 집계 verdict와 같은 verdict를 낸 첫 시도에서 가져온다. `timestamp`는 마지막 시도.
  4. `flaky=true` 조건: 시도들의 verdict가 다름, 또는 HTTP 단건에서 `status`가 다름, S4에서 `responded`가 다름, S5에서 `recovered`가 다름.
- 경계 표식: 응답 시간(S4는 `maxMs`)이 판정 프로브 타임아웃의 90% 이상이면(S2 36초, S4 27초, 15초 프로브 13.5초) attempts 항목에 `boundary=true`. 매트릭스에 표시한다. 프로브 타임아웃은 바꾸지 않는다(기준선 비교 보존, D-15).
- 15초 프로브에서는 DROP의 "30초 500"과 "45초 무응답"이 둘 다 무응답 RED로 같아진다. 이 차이는 하니스 판정 기준 밖이라 spike 기록과 usage-notes에만 남긴다(판정 기준을 바꾸지 않는다).
- 저널 불변식: 주입을 시도한 시도(판정 PASS/RED 또는 주입 실패 INVALID)마다 `source=report` 행 1개, `attempt`=1..n. NS 셀과 abort로 채운 INVALID 셀은 0행. `ReportVerifier`는 셀 키 전체(`injector|wiring|domain|service|scenarioId`)로 행을 매칭해 행 수와 각 행의 `verifyClean`을 확인한다.
- 반복은 비교 설정에서만 쓰고 비교 셀은 별도 저장소에 쌓이므로(6.9) 기준선·gap 리포트의 같은 키 셀을 덮지 않는다. "1회 측정 PASS가 3회 any-RED로 바뀌어 신규 red처럼 보이는" 문제가 생기지 않는다.
- 영향받는 코드: `RunConfig`(repeat, 허용 키), `RunUnit`(시나리오별 repeat), `RunPlanner.add`(병합 시 최댓값), `ScenarioRunner.Run`(시도 루프·집계), `Cell`(attempts, flaky), `Attempt`(신규 레코드), `Journal.JournalEntry`(attempt), `ReportVerifier`, `ReportRenderer`·`renderComparison`(표식).

### 6.7 비교 매트릭스 생성 (D-3)

- 새 태스크 `renderComparison` → `docs/tool-comparison/matrix.md`(덮어쓰기, 결정적).
- 입력: **비교 셀 저장소** `docs/reports/compare-cells.json`, 각 셀의 `runId` 저널 사본 `docs/reports/compare-journals/<runId>.jsonl`, 비교 설정(`config/compare-*.yaml`)의 주입기 정의, `docs/reports/ctk-results.json`.
- 저널 사본 규칙: 설정의 `report.keepJournals: true`면 `RunContext.finish`가 실행 저널을 사본 경로로 복사한다. 사본이 없는 셀은 표 3에서 빼고 표 아래에 누락 runId 목록을 출력한다. `compare-cells.json`이 참조하지 않는 사본은 `renderComparison`이 지운다.
- 표 1 **주입기 개요**: 주입기별 도구·버전, injectionPoint, unit, verifyMode, 지원 FaultKind.
- 표 2 **실측 매트릭스**: 행=(도메인, 대상, 시나리오), 열=(주입기, 배선) 조합(6.1 순서, 비교 설정에서는 주입기당 배선 1개). 값 서식: HTTP 단건 `verdict [일치 수] · status · elapsed`, S4 `verdict [일치 수] · 응답 n/15 · 최대 ms`, S5 `verdict · 복귀 여부`, NS는 `NS`. 표식: `flaky`, `boundary`, `self-reported`, `동일 규칙`(netem S1·S3). 비공개(`visibility: private`) 대상의 행(로컬 auth-user 비교)도 싣는다(기존 gap 리포트가 이미 이름·결과를 싣고 있어 새 노출이 아님, D-21).
- 표 3 **주입 운영 지표**: 주입기별 준비·주입·원복 소요(ms) 최소/중앙값/최대, 확인 결과 분포. 주석: "command 주입기 수치에는 어댑터 오버헤드(일회성 docker run 등)가 포함된다".
- 표 4 **Chaos Toolkit 대조**: 실험별 CTK 상태와 같은 장애의 하니스 셀. 해석 규칙을 표 아래에 고정 문구로 둔다(6.8).
- 생성물은 사람이 고치지 않는다. 해석은 선택 가이드에 쓴다.

### 6.8 Chaos Toolkit 실험 (D-7)

- `ctk/experiments/`에 실험 3개. HTTP 프로바이더만 쓴다(CTK 컨테이너에 docker.sock을 주지 않는다).
  - `s2-cm4sb-latency.json`: CM4SB 지연 3000ms. 가설: 판정 요청 200, 타임아웃 40초(하니스 S2와 같음).
  - `s7-cm4sb-error.json`: CM4SB 예외. 가설: 판정 요청 200, 타임아웃 15초. 장애가 사용자 응답을 바꾸는지 보는 가설이라 deviated가 "장애가 보였다"는 뜻이다.
  - `s1-toxiproxy-down.json`: Toxiproxy HTTP API(`toxiproxy:8474`)로 DB 프록시 비활성. 가설: 200, 15초.
- 실행: `CtkExperimentScenarioTest`(태그 ChaosScenario). petclinic, `cm4sb` 주입기(변형 이미지·env 기여), DB 배선 proxied로 `ChaosStack`을 띄운다(스택이 Toxiproxy를 소유하므로 프록시는 항상 있다). CTK는 Testcontainers `GenericContainer`(`chaostoolkit/chaostoolkit:1.21.4`, 스택 네트워크, `test-run` 라벨, docker.sock 마운트 없음, 실험 JSON은 읽기 전용 마운트)로 `chaos run --rollback-strategy always`를 실행하고 끝나면 종료된다. 서비스에는 네트워크 별칭 `service`가 붙는다(모든 스택에 붙여도 무해하므로 모든 스택).
- 실행 조건: 설정에 `cm4sb` 주입기가 있고 petclinic이 `cm4sb` 변형을 선언했을 때만. 아니면 실험을 돌리지 않고 사유를 `build/chaos/<runId>/ctk/skipped.txt`에 쓴다. `ctk-results.json`(docs)·meta.json·`RunPlanner.skipped`는 건드리지 않는다 — 공개·루트 설정 실행이 docs를 바꾸지 않게.
- 기록: `runId`와 실험별 status(completed/deviated/failed), 소요, 롤백 실행 여부, `residual`(clean|active)을 `docs/reports/ctk-results.json`(실행마다 덮어씀, 커밋)에, journal.json 원본은 `build/chaos/<runId>/ctk/`에.
- 잔존 확인: 테스트가 실험 후 `cm4sb.sh status`와 스택 프록시 enabled를 직접 조회해 `residual`을 기록한다. `chaosReport`는 `ignoreFailures`이므로 실패 신호는 `verifyReport`의 비교 검사가 낸다(6.9).
- 대조 셀 주의(표 4 고정 문구): `s1-toxiproxy-down`은 `-cm4sb` 변형 위에서 돌고 대조 셀(`toxiproxy|proxied|DB|petclinic|S1`)은 기본 이미지다. S0 셀로 두 이미지의 무장애 응답 차이를 함께 보인다.
- CTK 결과는 셀 저장소에 넣지 않는다. 판정 체계(tolerance)가 하니스(최소/이상)와 달라 같은 셀에 섞으면 오해를 만든다.

### 6.9 실행 설정과 CI

- **설정 최상위 `report`(신규, 선택)**: `{ cellStore: <경로>, gapReport: true|false, keepJournals: true|false }`. 비교 셀 저장소에서는 반복 1인 셀도 attempts 1개를 직렬화한다(매트릭스 값의 출처). gap 저장소의 셀 JSON은 바뀌지 않는다.
- **비교 검사(`verifyReport`)**: 셀 저장소가 gap 저장소가 아니면 ① 계획 키가 이번 runId로 존재 ② 셀·attempts에 INVALID 없음 ③ 반복 n SPI 셀(NS 제외) attempts 수 = n ④ CTK 조건 충족 시 `ctk-results.json` runId·실험 3개·residual clean을 검사하고, 어기면 non-zero. `gapReport: false`면 저널 요약 존재 검사를 생략한다. 근거: `chaosReport`가 `ignoreFailures`라 이 검사 없이는 INVALID·CTK 잔존이 CI 신호가 되지 않는다. 기본값은 `docs/reports/gap-cells.json`, `true`, `false`(기존 동작). 비교 설정은 `{ cellStore: docs/reports/compare-cells.json, gapReport: false, keepJournals: true }`. `gapReport: false`면 `chaosReport`의 `renderReport`·`renderJournals`가 아무것도 쓰지 않는다. 근거: 비교 실행이 기준선 비교·gap 리포트·저널 요약을 덮지 않게 한다(D-23).
- **`config/compare-petclinic.yaml`(신규, 공개)**: petclinic DB × 비교 주입기 7종 × 시나리오 S0, S1, S1b, S2, S3, S4, S5, S7. 배선은 toxiproxy·docker-pause proxied, 나머지 direct. `repeat: { S1b: 3, S2: 3, S4: 3 }`. 계획 56셀, 예상 NS 24키.
- **`config/compare-authuser-local.yaml`(신규, 로컬 전용)**: auth-user(MySQL, Redis) × `toxiproxy`·`netem`·`pumba`·`chaosblade-net` × DB·REDIS × S1, S1b, S2, S3, S5. 네트워크 계층 도구가 다른 프로토콜·다른 앱에서도 같은 판정을 내는지 본다. 같은 비교 셀 저장소를 쓴다. 수용 범위 밖의 참고 데이터다(AT 대상 아님, 실행했으면 verifyReport OK는 확인).
- **루트 `chaos-harness.yaml`·`config/ci-public.yaml`**: runs는 그대로. `docker-pause`에 새 필수 필드(`injectionPoint`, `unit`, `verifyMode`, `CALL_ERROR: unsupported`)만 추가. `selfTest: service` 주입기는 두지 않는다 → 기존 게이트·REQ-022(81셀) 불변.
- **Gradle 태스크**: `fetchTools`(도구 받기), `serviceSelfTest`(태그 `ServiceSelfTest`만 실행, 기본 `test`에는 포함하지 않음), `compareReport`(= `fetchTools` → `chaosReport` → `verifyReport` → `renderComparison`, `-Pchaos.config` 필수), `renderComparison`.
- **PR 게이트(gate.yml 기존 job)**: 기존 단계 + `./gradlew validateChaosConfig -Pchaos.config=config/compare-petclinic.yaml` step 추가. 새 단위 테스트(설정 바인딩·검증, compare 계획 56셀/NS 24키, 반복 집계, 매트릭스 렌더링, 변형 라벨 계산, tools.lock 정합)는 `Unit` 태그로 기존 `test`에서 돈다.
- **비교 job(`compare.yml`, 신규, `workflow_dispatch` + 주 1회 + PR `labeled`(라벨 `run-compare`일 때만))**: `./gradlew fetchTools buildImages -Pchaos.config=config/compare-petclinic.yaml -Pchaos.strictImages=true` → `./gradlew serviceSelfTest -Pchaos.config=…` → 누수 게이트(`--all-labels --tc-image`) → `./gradlew compareReport -Pchaos.config=…` → 누수 게이트. `timeout-minutes`·`concurrency` 지정. 새 workflow는 병합 전 dispatch할 수 없으므로 PR 라벨 run을 병합 전 증거로 쓴다. 산출물(matrix.md, compare-cells.json, ctk-results.json, 저널 사본)은 아티팩트로만 올린다. 커밋은 로컬 실행에서 한다.
- 로컬 커밋 절차(README에 기록): `./gradlew fetchTools buildImages serviceSelfTest compareReport -Pchaos.config=config/compare-petclinic.yaml` → (선택) 같은 명령을 `compare-authuser-local.yaml`로 → `./gradlew renderComparison -Pchaos.config=config/compare-petclinic.yaml`. gap 리포트·기준선은 건드리지 않는다.
- amd64 smoke(6.11)에서 7종 모두 동작했으므로 로컬 전용 분리는 하지 않는다.

### 6.10 서비스 스택 자체 검증 (REQ-020 개정)

- 새 테스트 `ServiceInjectorSelfTest`(태그 `ServiceSelfTest`, 기본 `test`에서 제외, `serviceSelfTest` 태스크로만 실행, `allowZeroInvocations`). 설정의 `selfTest: service` 주입기마다 `selfTestTarget`(주입기별, 기본 첫 `visibility: public` 대상, 비공개 대상도 명시 지정 가능) 스택을 띄운다. 대상이 없거나 주입기의 `imageVariant`를 선언하지 않았으면 로드 오류. 스택: 대상의 의존성 전부를 띄우고 주입은 DB에만, 배선은 6.1 표. 종류별 1회, 종류당 상한 150초. 판정은 요구사항명세 REQ-086의 종류별 표(LATENCY는 40초 프로브·baseline+1000ms).
- 지원 종류마다: inject → verifyActive=ACTIVE(`self-reported`면 UNVERIFIED도 허용하지 않고 ACTIVE 요구) → HTTP 증상 확인 → recover → verifyClean=INACTIVE → baseline 복귀.
- HTTP 증상 기준: LATENCY(1500ms) = 응답 시간 ≥ 1500ms; DOWN_REFUSE·DOWN_BLACKHOLE·RESET = 15초 내 비정상(5xx 또는 무응답); CALL_ERROR = 15초 내 5xx.
- 미지원 종류: `UnsupportedFaultException` 확인(기존 규칙).
- `HarnessSelfTest`(infra)는 `selfTest: infra` 주입기만 돈다.

### 6.11 amd64 CI smoke (설계 단계에서 실행 완료)

- 일회성 workflow(`smoke-amd64.yml`, workflow_dispatch)로 ubuntu-latest에서: netshoot `tc qdisc add … netem`, iptables REJECT/DROP, Pumba netem, ChaosBlade amd64 `blade create network delay`(netshoot 사이드카), cbjvm 변형 `blade prepare jvm`을 시도하고 결과를 로그로 남긴다. 필요하면 `sudo apt-get install -y linux-modules-extra-$(uname -r) && sudo modprobe sch_netem` 단계를 넣는다.
- 결과(2026-11-30, run 46423017334): 7종 모두 동작. `sch_netem`은 자동 로드됨. 상세는 spike 기록 "amd64 CI smoke" 절. throwaway 브랜치는 삭제했다. 로컬 전용 분리는 하지 않는다(D-22).

### 6.12 문서 산출물

- `docs/tool-comparison/README.md`: 비교 개요, 읽는 순서, 재실행 방법.
- `docs/tool-comparison/matrix.md`: 생성물(6.7).
- `docs/tool-comparison/usage-notes.md`: 도구별 사용 특이 사항. 필수 항목: 설치·권한(NET_ADMIN, docker.sock — 호스트 root 수준 권한이라 공유 러너에서 위험), 아키텍처, 원복 방식과 원복 책임 주체, 조용한 실패, BLACKHOLE 실패 단계(연결 수립 단계 차단 vs 연결 후 읽기 대기), 지연 중 커넥션 점유 여부, 실측 지표. spike 기록과 실측에서 나온 것만 쓴다.
- `docs/tool-comparison/selection-guide.md`: 목적(장애 의미, 계층, 운영 경로 유지, 앱 변경 허용 여부, 권한, 자동 원복)별 추천과 근거 셀. 규칙: n=1 셀은 방향성 근거로만, 응답 시간은 최소/최대로, 데이터로 뒷받침되지 않는 평가는 "추측"으로 표시.
- `docs/tool-comparison/decisions.md`: 결정 기록.
- 레포 README에 비교 실행 절차와 설정 필드 변경(필수 필드 추가)을 적는다.

## 7. 수용 테스트(E2E)

| ID | 검증 | 수준 | 실행 위치 |
|---|---|---|---|
| AT-1 | 설정 로더가 새 필드(`injectionPoint`, `unit`, `verifyMode`, `selfTest`, `selfTestTarget`, `hookTimeoutSeconds`, `service`, `prepare`, `cleanup`, `variants`, `repeat`, `report`, `CALL_ERROR`)를 바인딩하고, 잘못된 값(필수 필드 누락, 없는 변형, repeat 범위·키 오류, 서비스 변수 + selfTest infra, 화이트리스트 밖 변수)을 YAML 경로와 함께 거부한다 | 단위 | PR 게이트 |
| AT-2a | `selfTest: infra` 주입기의 기존 self-test가 green으로 유지된다 | 통합 | PR 게이트 |
| AT-2b | 새 주입기 5종이 `ServiceInjectorSelfTest`를 통과한다(6.10, `serviceSelfTest`) | 통합 | 비교 job, 로컬 |
| AT-3 | `buildImages`가 `-cm4sb`, `-cbjvm`을 만들고 출처 라벨을 단다. 기본 이미지가 바뀌면 strict에서 "기본 이미지 바뀜"으로 실패한다 | 통합 | 비교 job, 로컬(라벨 계산은 단위로 PR 게이트) |
| AT-4a | compare 설정 계획 = 56셀, 예상 NS 24키(6.1 표와 일치) | 단위 | PR 게이트 |
| AT-4b | `compareReport -Pchaos.config=config/compare-petclinic.yaml` 후 `verifyReport` OK, 56셀이 `compare-cells.json`에 존재, INVALID 0, 저널 불변식(6.6) 성립, `gap-cells.json`·gap 리포트·저널 요약은 바뀌지 않음 | E2E | 비교 job, 로컬 |
| AT-5 | 반복 집계 규칙(6.6의 1~4)과 경계 표식 | 단위 + E2E | PR 게이트 + 비교 |
| AT-6 | `renderComparison`이 표 1~4를 만들고, 같은 입력이면 같은 출력이다 | 단위 + E2E | PR 게이트 + 비교 |
| AT-7 | CTK 실험 3개가 실행되어 ctk-results.json에 상태가 남고, 실험 후 잔존 장애가 없다 | E2E | 비교 job, 로컬 |
| AT-8 | 누수: 비교 실행 후 `verify-no-leaks.sh --all-labels` 잔존 0(Pumba tc 이미지 ancestor 잔존 검사 추가 포함). 스윕 통합 테스트: 라벨 보조 컨테이너와 Pumba tc 보조 컨테이너가 스택 종료 후 남지 않는다 | E2E + 통합 | 비교 job, 로컬 |
| AT-9 | 1단계 회귀: 공개·루트 게이트 green, 기존 셀 verdict 변화는 1단계 분류 규칙으로만 보고 | 회귀 | PR 게이트 + 로컬 |

완료 정의: 요구사항명세의 대상 REQ 100% green, 위 수용 테스트 통과, 문서 작성·업로드.

## 8. 결정 요약

설계 본문의 결정은 D-1~D-17이며, 근거·대안·비용은 `docs/tool-comparison/decisions.md`에 있다(D-0, D-12~D-14 같은 본문 밖 결정도 그곳에 있다).

- D-1 netns 계열은 의존성 컨테이너 netns에 건다.
- D-2 `CALL_ERROR`·S7 추가, 기본 시나리오에는 넣지 않음.
- D-3 매트릭스는 생성물, 주입 단위·확인 방식 표기.
- D-4 모든 새 어댑터는 verify를 갖고 확인 방식 등급을 기록한다.
- D-5 새 도구는 command 주입기 + 어댑터 스크립트로 연결.
- D-6 앱 내부 도구는 petclinic 변형 이미지로만.
- D-7 Chaos Toolkit은 실험기로 비교, 결과는 별도 저장소.
- D-8 S1b·S2·S4만 3회 반복, 어느 시도든 RED면 RED.
- D-9 INSTANCE 도메인 도구 비교는 3단계로.
- D-10 command 주입기 필수 필드 규칙 유지, 기존 설정 갱신.
- D-11 새 주입기 자체 검증·비교 실행은 PR 게이트가 아닌 비교 job.
- D-15 판정 프로브 타임아웃을 바꾸지 않는다.
- D-16 S5는 DOWN_REFUSE 고정 유지(복구 데이터 공백 수용).
- D-17 S0(무장애) 시나리오로 변형 이미지 교란을 측정.
- D-18~D-22 REQ-020 개정·prepare 훅·정리 스윕·비공개 행·amd64 smoke(decisions.md).
- D-23 비교 실행은 별도 셀 저장소(`compare-cells.json`)에 쌓고 gap 리포트·기준선을 건드리지 않는다.
- D-24 auth-user 교차 실행은 루트가 아닌 로컬 전용 비교 설정으로.

## 9. 빌더에게 남기는 것

- 어댑터 스크립트 내부(대기·재시도, 출력 정규화)의 세부.
- `renderComparison` 표 서식 세부(열 순서는 6.1 표 순서).
- 리뷰 지적 처리 내역은 decisions.md "개정 1 리뷰 처리" 절에 있다.
