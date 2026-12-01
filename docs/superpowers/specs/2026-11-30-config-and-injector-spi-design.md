# spring-chaos-harness 1단계: 설정 파일 대상 정의 + 주입기 교체 구조 + 운영 정비 — 설계문서

- 작성일: 2026-11-30 (개정 1: 외부 맥락 없는 빌더 점검 + 3벤더 리뷰 반영. 반영 내역은 부록 A / 개정 2: 결함 수정 범위 제거, 사용자 결정 / 개정 3: 요구사항명세 리뷰 역전파, 5.14 / 개정 4: 구현·리뷰 결과 역전파, 5.14-18~21)
- 상태: 설계(brainstorming 산출물). 요구사항명세·구현 이전
- 브랜치/worktree: `feat/config-injector-spi` / `<workspace>/spring-chaos-harness-wt-injector`
- 기준 커밋: `f2e996b` (2026-08-10)
- 선행 문서: [2026-07-20 설계](2026-07-20-spring-chaos-harness-design.md), [2026-07-20 요구사항명세](../requirements/2026-07-20-spring-chaos-harness-requirements.md), [2026-07-20 구현 계획](../plans/2026-07-20-spring-chaos-harness.md)

## 1. 의도와 배경

### 1.1 왜 하는가
최종 목적은 **"목적과 상황에 따라 장애주입 도구를 고르는 의사결정의 근거 데이터와 경험"** 을 만드는 것이다. 도구 하나로 모든 장애 상황을 해결할 수 없다는 전제에서 출발한다. 근거 데이터는 두 종류다.

1. **문서 비교**: 기능·동작 방식·장단점. 저장소 밖 조사 문서(`~/fault-injection-research/fault-injection-tools-survey.md`)가 출발점이며, 2단계에서 저장소 `docs/`로 옮겨 갱신한다.
2. **사용 경험 데이터**: 같은 대상·같은 시나리오·같은 판정 기준에서 각 도구를 실제로 돌린 결과(지원/미지원/지원하되 특이 사항)와 사용 과정의 특이 사항(필요 권한, 설치 단계, 원복 실패, 소요 시간 등).

2번을 만드는 실측 비교대가 spring-chaos-harness다. 2단계에서 **단독 호스트·쉘 환경 도구**(Toxiproxy, ChaosBlade, Chaos Toolkit, Chaos Monkey for Spring Boot, 그 외 Pumba·`tc netem`·stress-ng 등. AWS·쿠버네티스에 묶인 도구 제외)를 비교한다. 1단계(이 문서)는 그 비교가 가능하도록 하니스 구조를 바꾸고, 2026-11-29 점검에서 드러난 한계·미완을 해소한다.

### 1.2 현재 상태 (2026-11-29 점검)
- 대상 6개가 `Targets.java`에 15개 인자 record로 하드코딩되어 있다. 새 대상을 붙이려면 Java를 고쳐야 한다.
- 장애 주입이 `Faults`(Toxiproxy 클라이언트 직접 호출)에 고정되어 있고, `Dependency` enum에 Toxiproxy 포트가 박혀 있다.
- 게이트(`./gradlew test`)는 로컬 green(3m58s, 컨테이너 잔존 0)이지만 다음 문제가 있다.
  - 하니스 self-test·누수 게이트가 비공개 이미지(`Targets.DIARY`, `Targets.COMMUNITY`)에 고정되어 있다.
  - 이미지가 4개월 전 빌드이고, 소스와 일치하는지 알 방법이 없다.
  - 이 workspace에는 `spring-petclinic`이 sibling 위치에 없다.
  - CI는 SonarQube만 돌리고 `-x test`로 테스트를 건너뛴다. JDK도 17로 툴체인 21과 다르다.
  - 최신 이미지로 `chaosReport`를 재실행한 기록이 없다.
- 리포트: 74개 셀, red 12(파일은 83줄). 리포트는 대상 하나가 끝날 때마다 파일 전체를 다시 쓰고 표 행만 보존한다. verdict는 `minMet` boolean에서 파생된다.
- 미완:
  - 하니스 밖 사용처가 없다.
  - 외부인이 README를 따라 할 수 없다.
- 문서 드리프트: 요구사항 매트릭스가 옛 이름의 테스트 클래스·Gradle 태스크를 참조한다. 현재 이름은 `DbFaultScenarioTest`/`chaosReport`다. `db-chaos-guide.md`도 옛 태스크명을 안내한다. REQ-014~016은 매트릭스에 없다. <!-- doc-drift:ignore -->

## 2. 목표 / 비목표 / 반목표

### 2.1 목표
- G1. 대상 정의를 **YAML 설정 파일**로 옮긴다. Java를 고치지 않고 대상을 추가·제외할 수 있어야 한다.
- G2. **주입기 교체 구조(Injector SPI)** 를 도입한다. 기존 Toxiproxy 주입을 첫 어댑터로 옮기고, 범용 **command 어댑터**를 두 번째 구현으로 넣어 구조를 실증한다(안 C). 2단계 도구가 쓸 확장점(`customize`, 배선 선택)도 1단계에서 테스트로 실증한다.
- G3. 리포트에 **주입기 차원**을 더한다. 결과는 명시적 verdict(`pass`/`red`/`N/S`/`N/A`/`INVALID`)로 남기고, 셀마다 출처(실행 ID·이미지·리비전)를 붙인다. 자동 수집 가능한 사용 특이 사항은 **주입기 저널**로 남긴다.
- G4. 공개 대상과 인프라 전용 스택만으로 게이트가 돌게 하고, **CI에서 게이트를 실제로 실행**한다.
- G5. **이미지 노후 감지**를 둔다.
- G6. (삭제, 개정 2) 결함 수정과 그 재검증은 이 도구의 일이 아니다. 하니스의 역할은 장애 주입 → 결함 검출 → 도구별 데이터 산출까지다.
- G7. 최신 이미지로 `chaosReport`를 재실행하고, 2026-08-10 기준선과의 변화를 남긴다.
- G8. 문서 드리프트를 해소하고 자동 점검을 둔다.
- G9. 처음 쓰는 사람이 **README만으로 petclinic quickstart를 완주**하는지 맥락 없는 에이전트로 검증한다.

### 2.2 비목표
- **대상 서비스의 결함을 수정하지 않는다.** tainted와 petclinic 모두 해당한다. 검출된 결함은 다음 도구 비교에서도 검출되는지 확인할 기준으로 그대로 둔다(사용자 결정, 2026-11-30). 타임아웃 설정만 바꾼 "강화본" 대상처럼 결함을 고쳐보는 성격의 대상도 두지 않는다.
- 2단계 도구 어댑터(ChaosBlade, Chaos Monkey for Spring Boot, Pumba 등), Chaos Toolkit 실행 모드, 도구 비교 문서.
- tainted 레포 공개 전환(사용자 결정 사항, 하지 않음).
- 라이브러리 배포. 하니스는 테스트 프로젝트 형태를 유지한다.
- Kafka의 direct 배선. 광고 리스너 재구성이 필요하므로 2단계에서 필요할 때 다룬다.

### 2.3 반목표 (돌아가도 실패로 보는 것)
- 주입기를 바꾸면 같은 이름의 시나리오가 **다른 장애 의미**로 실행되거나, 다른 판정 기준으로 판정됨.
- 미지원·비적용 조합이 조용히 빠지거나 `pass`로 보임.
- 원복 실패가 다음 시나리오로 전이되어 거짓 red/green이 나옴.
- 설정 오타가 기본값에 묻히거나, 잘못된 설정으로 돈 실행이 정상 리포트처럼 보임.
- 과거 리포트 셀(74개)의 의미가 바뀌어 기준선과 비교할 수 없게 됨.
- 새 테스트가 게이트 태그에서 빠져 0건 실행인데 green으로 보임.

## 3. 제약
- JDK 21, Gradle, JUnit 5, Testcontainers 1.21.x. 실행 환경은 Docker Desktop 29.x(macOS)와 GitHub Actions `ubuntu-latest` 양쪽이다.
- 하니스는 대상 레포를 수정하지 않는다(예외 없음).
- tainted 레포는 비공개다. CI는 시크릿 `TAINTED_READ_TOKEN`이 있을 때만 다루고, 없으면 건너뛴 사실을 job summary에 명시한다.
- 테스트 자원 정리 규칙(라벨 `test-run`, 누수 0)을 새 주입기·이미지에도 똑같이 적용한다.
- Gradle 속성은 `chaos.*`로 통일한다: `-Pchaos.config`, `-Pchaos.targets`, `-Pchaos.strictImages`. 기존 `-Ptags`는 유지한다.

## 4. 접근안 (사용자 선택: C)

| 안 | 내용 | 장점 | 단점 |
|---|---|---|---|
| A. Java 인터페이스 + 도구별 전용 어댑터 | `FaultInjector` 아래 도구별 Java 어댑터. 쓸 주입기는 YAML에서 선택 | 도구 API로 주입 상태를 검증할 수 있고, 미지원이 기계적으로 기록되며, self-test를 주입기별로 재사용할 수 있음 | 도구를 추가할 때마다 Java 코드가 필요함 |
| B. 쉘 명령 어댑터만 | YAML에 장애별 주입·복구 명령을 적고, 하니스가 `ProcessBuilder`로 실행·판정 | 도구를 추가할 때 코드가 필요 없고, 쉘 환경이라는 비교 조건과 맞음 | 주입 검증이 종료 코드 수준에 그치고, 특이 사항이 명령 문자열에 묻힘 |
| **C. A + B 결합 (선택)** | A의 인터페이스에 범용 `command` 어댑터를 포함 | 비교 정밀도와 확장 속도를 함께 얻음 | 구현량이 가장 많음 |

선택 이유: 의사결정 근거 데이터를 만들려면 "지원/미지원/특이 사항"이 기계적으로 기록되어야 하고(A), 후보 도구를 적은 비용으로 늘리려면 B가 필요하다. LLM 에이전트는 실행에 관여하지 않는다. 명령 실행과 판정은 모두 하니스 코드가 결정적으로 수행한다.


## 5. 설계

### 5.1 전체 구조
```
chaos-harness.yaml ─► validateChaosConfig(Gradle, 실패 시 모든 태스크 중단)
                          │
                    HarnessConfig ─ targets[] · injectors{} · runs[] · stack{}
                          │
              RunPlanner: 실행 단위 = (대상 × 주입기) 스택 1개
                          │
   ChaosStack(배선 소유: DB·Toxiproxy·Kafka·Redis·서비스) ◄─ injector.customize(StackSpec)
                          │                                   injector.onStackStarted(StackContext)
     시나리오 카탈로그(5.4) ── 필요 FaultKind 조회 ─► injector.inject(FaultSpec) → FaultHandle
                          │                         injector.verifyClean(dep) (시나리오 경계)
                          ▼
   판정식(불변: HttpProbe + minMet/idealMet 조건) → Cell(Verdict 명시)
                          ▼
   build/chaos/<runId>/cells.jsonl · journal.jsonl  ──► docs/reports/gap-cells.json(병합 저장소)
                                                       └► 렌더링: docs/resilience-gap-report.md
                                                                  docs/injector-journal/<injector>.md
```

### 5.2 설정 파일 (G1)

**파일 구성**
| 파일 | 내용 | 쓰임 |
|---|---|---|
| `chaos-harness.yaml`(루트) | 6개 대상 전부: tainted 5 + petclinic. runs는 현행 범위를 그대로 재현 | 로컬 전체 실행 |
| `config/ci-public.yaml` | petclinic. 주입기 toxiproxy·docker-pause, runs는 5.14-1 | CI 게이트, quickstart |

**경로 규칙**: 모든 상대경로의 기준은 **하니스 레포 루트**다. 설정 파일 위치와 무관하다.

**치환 문법(단일)**
| 문법 | 의미 | 허용 필드 |
|---|---|---|
| `${env:NAME}` / `${env:NAME:-default}` | 환경변수 | `targets[].source.dir`, `targets[].env.*` 값 |
| `${chaos.<var>}` | 실행 시점 변수: `dep.container`, `dep.host`, `dep.port`, `service.container`, `fault.ms`, `fault.kbps`, `run.id` | `injectors.*.faults.*.inject/recover/verify` argv 원소 |
| `$${` | `${`를 문자 그대로 쓰기 위한 이스케이프 | 전 필드 |

- 그 밖의 중괄호(예: `{{.State.Paused}}`)는 문자 그대로 둔다.
- 미정의 `${chaos.*}` 변수와 허용되지 않은 필드의 치환은 **로드 시 오류**로 처리한다.
- `infraOnly` 스택(5.5)에서 `service.*` 변수를 참조하면, 그 주입기의 self-test 조합을 로드 시 오류로 처리한다.

**필드 표(요지. 세부 이름은 빌더 재량이되 의미는 고정)**
| 경로 | 필수 | 기본값 | 의미 |
|---|---|---|---|
| `version` | 예 | — | `1`이 아니면 오류 |
| `stack.toxiproxyImage` | 아니오 | `ghcr.io/shopify/toxiproxy:2.11.0` | 배선용 프록시(스택 소유, 5.3) |
| `targets[].name` | 예 | — | 유일해야 함 |
| `targets[].image` | 예 | — | |
| `targets[].port`, `profile`, `health`, `baseline`, `stimulus` | 예 | — | 기존 `ChaosTarget` 필드. `stimulus` = 옛 `dbEndpoint` |
| `targets[].db.kind` | 예 | — | `mysql` \| `postgres` |
| `targets[].db.schema` | 예 | — | |
| `targets[].db.lockTable` | 아니오 | 없음 → S6은 `N/A` | |
| `targets[].env` | 아니오 | `{}` | 추가 env. 옛 `needsDiaryStub`은 `SERVICES_DIARY_URL: http://localhost:1`로 표현 |
| `targets[].dependencies.kafka` | 아니오 | `false` | |
| `targets[].dependencies.redis` | 아니오 | 없음 | `{hostEnv, portEnv}` |
| `targets[].kafkaChain` | 아니오 | 없음 | K1/K2 정의: `{topic, payloadTemplate, resultPath, jsonPath}`. analytics에만 존재 |
| `targets[].source.dir` | 아니오 | 없음 → 빌드·노후 점검 생략을 명시 로그 | |
| `targets[].source.ref` | 아니오 | 없음 | 기대 브랜치. 있으면 그 dir의 HEAD 브랜치와 일치해야 함 |
| `targets[].source.build` | `dir`가 있으면 예 | — | `docker-build`(dir의 Dockerfile) \| `dockerfile:<harness 기준 경로>` |
| `targets[].source.jarBuild` / `artifact` | 아니오 | — | jar 선빌드 명령, 산출물 glob(예: `target/spring-petclinic-*.jar`, `*sources*` 제외) |
| `targets[].visibility` | 아니오 | `public` | `private`이면 CI 토큰 분기 대상 |
| `injectors.<name>.type` | 예 | — | `toxiproxy` \| `command` |
| `injectors.<name>.faults.<FaultKind>` | command면 **모든 FaultKind를 명시** | — | `{inject, recover, verify?, verifyExpect?, timeoutSeconds?}` 또는 `unsupported` |
| `runs[]` | 예 | — | `{targets, injectors, domains, scenarios?}` |
| `defaults.probeTimeoutSeconds` | 아니오 | 15 | SPI 판정 프로브(S0·S1·S1b·S3·S6·S7) 타임아웃(초). S2(40초)·baseline(10초)·복귀 대기(30초)는 고정 |

**검증(두 단계, 모두 테스트 밖 Gradle 태스크 `validateChaosConfig`에서 실행)**
1. 구문 검증(구현 노트: Jackson 역직렬화 기능 대신, YAML 경로를 정확히 보고하려고 `JsonNode`를 경로 추적 수동 바인더로 바인딩했다. `STRICT_DUPLICATE_DETECTION`으로 중복 키도 오류다): Jackson YAML(`jackson-dataformat-yaml`, 버전은 wiremock이 끌어오는 `jackson-databind`와 BOM으로 정렬). 알 수 없는 키, 필수 creator 속성 누락, null primitive는 오류로 처리한다(`FAIL_ON_UNKNOWN_PROPERTIES`, `FAIL_ON_MISSING_CREATOR_PROPERTIES`, `FAIL_ON_NULL_FOR_PRIMITIVES`, `FAIL_ON_NULL_CREATOR_PROPERTIES`). `unsupported` 문자열과 객체가 섞이는 다형 값은 커스텀 역직렬화기로 받는다.
2. 의미 검증:
   - 참조 무결성: runs → targets/injectors 이름이 실제로 있는지
   - 대상이 갖지 않은 도메인(예: petclinic × REDIS)이 runs에 있으면 오류
   - 이름 중복, command 주입기의 FaultKind 누락, 치환 변수 규칙, `version` 값
- 오류 메시지는 **파일 경로 + YAML 경로(`targets[2].db.kind`) + 기대값**을 담는다.
- `test`·`chaosReport`·`buildImages`가 모두 `validateChaosConfig`에 의존하고, 이 태스크에는 `ignoreFailures`가 없다. 따라서 설정이 잘못되면 `chaosReport`도 non-zero로 끝나고 리포트 파일을 건드리지 않는다.

**`Targets.java` 삭제**: 테스트는 `HarnessConfig.load()`가 돌려주는 대상을 쓴다. 기존 6개 대상의 값은 루트 YAML로 그대로 옮긴다(과거 셀과 비교 가능하게).

**루트 `runs`(현행 범위 재현)**
```yaml
runs:
  - { targets: [diary, analytics, mindgraph, auth-user, community, petclinic],
      injectors: [toxiproxy], domains: [DB] }
  - { targets: [diary, analytics, mindgraph, community], injectors: [toxiproxy], domains: [KAFKA] }
  - { targets: [auth-user, mindgraph], injectors: [toxiproxy], domains: [REDIS] }
  - { targets: [diary, auth-user, petclinic], domains: [INSTANCE] }
  - { targets: [petclinic], injectors: [toxiproxy, docker-pause], domains: [DB],
      scenarios: [S1, S1b, S2, S3, S5] }
  - { targets: [petclinic], injectors: [docker-pause], domains: [DB], scenarios: [S1b],
      wiring: { DB: direct } }
```

### 5.3 주입기 SPI와 스택 배선 (G2)

**소유권(고정)**: Toxiproxy 컨테이너와 의존성별 프록시는 **`ChaosStack` 소유**다(배선 계층). 주입기가 toxiproxy가 아니어도 프록시는 toxic 없이 투명하게 존재한다. `ToxiproxyInjector`는 `StackContext.proxy(dep)`를 받아 toxic과 enable 상태만 조작한다. 프록시 포트·이름은 `Dependency` enum에서 `StackWiring`으로 옮긴다(SPI 시그니처에 도구 종속이 새지 않게).

```java
public interface FaultInjector extends AutoCloseable {
    String name();
    InjectionPoint injectionPoint();          // NETWORK_PROXY | CONTAINER_NETNS | IN_PROCESS | CONTAINER_RUNTIME | HOST
    Set<FaultKind> supported(Dependency dep);
    default void customize(StackSpec spec) {}             // 기동 전 기여
    default void onStackStarted(StackContext ctx) {}      // 기동 후 준비
    FaultHandle inject(FaultSpec spec);                   // 미지원이면 UnsupportedFaultException
    Verification verifyClean(Dependency dep);             // 주입 잔존 없음 확인(시나리오 경계)
    @Override void close();
}
public interface FaultHandle extends AutoCloseable {
    Verification verifyActive();                          // 주입 직후 활성 확인
    @Override void close();                               // 원복. 멱등. 실패 시 RestoreFailedException
}
public enum Verification { ACTIVE, INACTIVE, UNVERIFIED }
public enum FaultKind { DOWN_REFUSE, DOWN_BLACKHOLE, LATENCY, RESET, TIMEOUT, BANDWIDTH }  // 2단계 확장
public record FaultSpec(FaultKind kind, Dependency dependency, Map<String, Long> params) {}
```
- `StackSpec`(기동 전, 쓰기): `addContainer(GenericContainer, alias)`(라벨 `test-run` 자동 부착), `serviceEnv(k, v)`, `serviceCapAdd(cap)`, `serviceBind(host, container)`. 배선(`proxied`/`direct`)은 주입기가 아니라 **설정의 `runs[].wiring`이 정한다**(5.14-2). `StackSpec.wiring(dep)`은 읽기 전용이다.
- `StackContext`(기동 후, 읽기): `containerId(role)`(role = `service`/`db`/`kafka`/`redis`/추가 alias), `proxy(dep)`(toxiproxy 배선일 때만), `network()`, `runId()`, `wiring(dep)`(`proxied`/`direct`).

**장애 의미 구분**: Toxiproxy의 비활성화는 **연결 거부**(`DOWN_REFUSE`)다. `docker pause`는 TCP 핸드셰이크는 성립하지만 응답이 오지 않는 **블랙홀**(`DOWN_BLACKHOLE`)이다. 둘을 같은 "down"으로 기록하면 비교 데이터가 오염되므로 FaultKind로 분리한다. Toxiproxy는 `timeout` toxic(0 = 무기한)으로 `DOWN_BLACKHOLE`도 지원한다.

**어댑터**
| 어댑터 | 지원 | verifyActive / verifyClean |
|---|---|---|
| `ToxiproxyInjector` | DB/KAFKA/REDIS × 6종 전부 | 프록시 enabled 상태와 toxic 목록 조회 |
| `CommandInjector` | YAML이 명시한 종류 | `verify` 명령 stdout(trim)을 `verifyExpect`와 비교. `verify`가 없으면 `UNVERIFIED` |

- `CommandInjector`는 argv를 쉘 없이 실행한다(쉘이 필요하면 `["sh","-c",…]`를 명시). stdout/stderr는 파일로 리다이렉트해 파이프 교착을 막는다. 저널에는 앞 2KB만 남긴다.
- 타임아웃(기본 30초) 시 `ProcessHandle.descendants()`까지 포함해 강제 종료한다. recover가 실패하면 1회 재시도하고, 그래도 실패하면 `RestoreFailedException`을 낸다.
- 1단계 실증 구성 `docker-pause`: `DOWN_BLACKHOLE`만 지원한다(DB 컨테이너 pause/unpause, verify = `docker inspect -f {{.State.Paused}} ${chaos.dep.container}`, expect `true`). 나머지 FaultKind는 `unsupported`.

**판정 불변 원칙**: 시나리오의 판정식(어떤 `HttpProbe` 결과를 minMet/idealMet으로 보는가)은 주입기와 무관한 같은 코드다. 바뀌는 것은 주입 호출 경로뿐이다(`faults.down()` → `try (var h = injector.inject(spec)) {…}`).

**원복·검증 규칙표**
| 시점 | 결과 | 처리 |
|---|---|---|
| 주입 직후 `verifyActive` | ACTIVE | 계속 진행 |
| | UNVERIFIED | 계속 진행. 셀 근거에 `(주입 미검증)` 표시 |
| | INACTIVE | 해당 셀 `INVALID(주입 실패)`, 프로브하지 않음 |
| 원복 후 `verifyClean` | INACTIVE(깨끗함) | 다음 시나리오 진행 |
| | UNVERIFIED | `awaitBaseline` 복귀를 대체 원복 증거로 사용. 실패하면 아래 행과 같이 처리 |
| | ACTIVE 또는 `RestoreFailedException` | **이미 측정한 셀은 유지**하고 근거에 `restore-failed` 표시. 같은 (대상, 주입기) 실행 단위의 남은 시나리오는 실행하지 않고 각각 `INVALID(선행 원복 실패)` 셀로 기록. 스택은 강제 폐기 |
| 시나리오가 요구하는 FaultKind가 미지원 | — | 셀 `N/S`(프로브 없음) |
| 시나리오가 대상에 비적용(예: lockTable 없음) | — | 셀 `N/A` |

**실행 단위**: `(대상 × 주입기)`마다 스택 1개를 띄운다. 주입기마다 `customize`가 다를 수 있기 때문이다. SPI 밖 도메인(INSTANCE, S4·S6의 jdbc-side 부분)은 주입기 축과 곱하지 않는다. 대상당 1회, 그 대상의 첫 번째 runs 항목 스택에서 실행한다. 그래서 `chaosReport` 시간은 대략 "SPI 도메인 셀 × 주입기 수"만큼 늘어나고, 이는 수동 실행 job으로 흡수한다.

**확장점 실증(1단계 범위)**
- 테스트 전용 주입기 `SidecarProbeInjector`(src/test 하위, 설정에 노출하지 않음)로 `customize`를 검증한다: 라벨 붙은 사이드카를 추가하고, 서비스 env를 주입하고, `onStackStarted`가 컨테이너 ID를 받는지 확인한다. 스택 종료 후 사이드카가 남지 않는지도 본다.
- 루트·공개 설정의 `wiring: { DB: direct }` runs 항목으로 docker-pause S1b를 1회 돌려 `wiring=direct` 셀을 생성한다(DB 한정).

### 5.4 시나리오 카탈로그
| ID | 이름 | 필요 수단 | 도메인 | 대상 요건 | 판정식(불변) |
|---|---|---|---|---|---|
| S1 | down(거부) | `DOWN_REFUSE` | DB/KAFKA/REDIS | — | 유한 응답 / 이상 = 503 |
| S1b | down(블랙홀) | `DOWN_BLACKHOLE` | DB/KAFKA/REDIS | — | S1과 같음 (신규) |
| S2 | latency+3s | `LATENCY(3000)` | DB/KAFKA/REDIS | — | 유한 응답 / 이상 = 5xx 빠른 실패 |
| S3 | reset | `RESET` | DB/KAFKA/REDIS | — | 유한 응답 / 이상 = HTTP <500 |
| S5 | recover | `DOWN_REFUSE` 후 close | DB/KAFKA/REDIS | — | 30초 내 baseline 복귀 |
| S4 | pool-exhaust | `LATENCY(2000)` + 동시 15요청 | DB | — | 전부 응답 / 이상 = 최대 <15초 |
| S6 | table-lock | jdbc-side(SPI 밖) | DB | `db.lockTable` | 유한 응답 / 이상 = 5xx |
| K1 | consume-chain | 주입 없음(소비 체인 정상 동작 확인) | KAFKA | `kafkaChain` | 기존과 같음 |
| K2 | catch-up | `DOWN_REFUSE`(KAFKA) + 호스트 직접 발행 | KAFKA | `kafkaChain` | 기존과 같음 |
| I1~I4 | freeze/kill/cpu/memory | docker-api(SPI 밖) | INSTANCE | — | 기존과 같음 |

- 기본 runs에서 S1b는 생략한다. 위 루트 runs의 마지막 항목처럼 명시했을 때만 실행해 기존 셀 수를 유지한다.
- `scenarios`가 없으면 그 도메인의 기본 시나리오 집합(S1b 제외)을 돈다.
- `KafkaChainScenarioTest`는 SPI로 옮기고, 대상의 `kafkaChain` 블록에서 토픽·엔드포인트를 읽는다. 실행 계획에 `kafkaChain`을 가진 대상이 없으면 `Assumptions`로 skip하고, 그 사실을 콘솔과 리포트 메타에 남긴다.

### 5.5 공개 자원만으로 게이트 (G4)
| 테스트 | 스택 | 비고 |
|---|---|---|
| `HarnessSelfTest` | `ChaosStack.infraOnly(POSTGRES)`와 `infraOnly(MYSQL)` × 설정의 주입기 | 서비스 컨테이너 없음. PG 커버리지(REQ-003) 유지 |
| `SqlFaultsSelfTest` | `infraOnly(POSTGRES)`, `infraOnly(MYSQL)` | 비공개 COMMUNITY 의존 제거 |
| `LeakGateTest` | 서비스 포함 스택(설정의 첫 번째 `public` 대상) | |
| `ServicePreconditionTest` | 설정의 모든 대상 | |
| `ConfigSelfTest` 등 신규 단위 테스트 | 없음 | 새 태그 `Unit` |

- **self-test 프로브 타임아웃**: `probeConnection()`에 connect/socket 타임아웃(MySQL `connectTimeout=3000&socketTimeout=3000`, PG `connectTimeout=3&socketTimeout=3`)을 둔다. 각 self-test를 `assertTimeoutPreemptively(30s)`로 감싼다. 기대 증상은 FaultKind별로 선언한다: `DOWN_REFUSE`는 즉시 예외, `DOWN_BLACKHOLE`과 `TIMEOUT`은 타임아웃 예외, `LATENCY`는 지연 실측, `RESET`은 리셋 예외, `BANDWIDTH`는 대용량 전송 지연.
- **게이트 태그**: `test` 태스크는 `HarnessSelfTest`, `Precondition`, `Unit`을 포함한다. 게이트가 실제로 실행한 테스트 클래스 집합을 확인하는 `verifyGateCoverage` 태스크를 둔다. 이 태스크는 JUnit XML을 읽고, 기대 목록(빌드 스크립트에 명시)에 있는데 실행 0건인 클래스가 있으면 실패한다. `test`가 끝나면 이 태스크를 실행한다(`finalizedBy`).

### 5.6 리포트·저널 (G3)

**데이터 모델**
- `Cell { runId, injector, wiring, domain, service, scenario, verdict(PASS|RED|NS|NA|INVALID), minMet, idealMet, evidence, imageId, sourceRev, harnessSha, timestamp }`
- 판정식이 minMet/idealMet을 계산하고, verdict는 명시적으로 저장한다. PASS/RED는 minMet에서 정해지고, NS/NA/INVALID는 위 규칙표에서 정해진다.

**수명 모델**
1. 실행마다 원자료를 `build/chaos/<runId>/cells.jsonl`, `journal.jsonl`에 쓴다(`runId` = 시각 + 짧은 난수).
2. 병합 저장소 `docs/reports/gap-cells.json`(커밋 대상)은 키 `injector|wiring|domain|service|scenarioId`로 병합하며, 이번 실행이 이긴다(키 규칙은 5.14-3). 셀마다 출처 필드가 있으므로 병합된 과거 행도 자기 출처를 정직하게 보여준다.
3. `docs/resilience-gap-report.md`는 병합 저장소를 **렌더링한 산출물**이다. Markdown을 다시 파싱하지 않는다. 그래서 하단 절이 사라지거나 행이 잘못 파싱되는 문제가 없다.
   - 열: `주입기 | 배선 | 도메인 | 서비스 | 시나리오 | verdict | 최소신호 | 이상신호 | 근거 | 실행`
   - 정렬: 도메인 → 서비스 → 시나리오 → 주입기
   - 합계는 verdict별로 따로 센다(`pass n / red n / N/S n / N/A n / INVALID n`).
   - 현재 설정에 없는 대상의 셀은 표에서 숨기고 "숨긴 셀 n개(설정 외 대상)"로 적는다.
4. **기준선**: 현재 리포트를 `docs/reports/2026-08-10-baseline.md`로 보존한다. 일회성 이관기가 그 표를 `gap-cells.json`에 넣는다. 이때 injector는 S6이면 `jdbc-side`, INSTANCE면 `docker-api`, 나머지는 `toxiproxy`로 채운다. verdict는 PASS/RED로, `N/A:` 근거가 있는 기존 S6 셀은 `NA`로 바꾼다. 출처는 `runId=baseline-2026-08-10`, `harnessSha=f2e996b`다. 리포트 하단 "기준선 대비 변화" 절은 렌더링 때마다 기준선과 셀 단위로 비교해 다시 생성한다.
- 렌더링은 `chaosReport` 마지막 단계와 별도 태스크 `renderReport`에서 수행한다.

**주입기 저널**
- 원자료는 `build/chaos/<runId>/journal.jsonl`이다. 행마다 runId, harnessSha, target, scenario, FaultKind, 주입 소요 ms, 복구 소요 ms, verifyActive/verifyClean 결과, 예외 요약, 출처(`selftest`|`report`)를 담는다.
- `docs/injector-journal/<injector>.md`는 **`chaosReport` 실행분만** 집계해 다시 생성하는 요약이다. 내용은 주입기 메타(InjectionPoint, `customize`가 선언한 cap·사이드카·env), FaultKind별 건수, 주입·복구 소요 p50/p95, 실패·INVALID 건수와 대표 사유다. 게이트 실행으로는 이 파일이 바뀌지 않는다.
- CI는 `build/chaos/**`를 artifact로 업로드한다.

### 5.7 이미지 빌드와 노후 감지 (G5)
- `scripts/build-images.sh`의 로직을 Gradle 태스크 `buildImages`(`-Pchaos.targets=a,b`)로 옮긴다. 근거는 설정의 `source`이며, 스크립트는 하위호환 래퍼로 남긴다.
- jar 선빌드와 산출물 선택은 `jarBuild`/`artifact`로 하고, 임시 빌드 컨텍스트에 `app.jar`로 복사한다(현행 petclinic 방식).
- 일부 대상 빌드가 실패해도 나머지는 계속 빌드한다. 마지막에 실패 목록과 함께 non-zero로 끝난다.
- 이미지 라벨:
  - `org.opencontainers.image.revision` = 소스 HEAD SHA
  - `chaos.dirty` = 작업트리 변경 여부
  - `chaos.ref` = 브랜치
  - `chaos.dockerfile.sha` = 하니스 측 Dockerfile을 쓸 때 그 파일의 해시
- 노후 판정 로직은 지원 클래스 `ImageFreshness` 하나에 둔다. `ServicePreconditionTest`가 대상마다 호출한다.
  - 다음 중 하나면 노후다: 라벨이 없음, SHA ≠ 현재 HEAD(`source.ref`가 있으면 그 ref), `chaos.dirty=true`, 현재 작업트리가 dirty, Dockerfile 해시 불일치.
  - 기본은 경고(콘솔·테스트 리포트)이고, `-Pchaos.strictImages=true`이면 실패한다. CI 기본값은 true다.
  - `source.dir`을 지정하지 않았으면 "점검 생략" 로그를 남긴다. 지정했는데 디렉터리가 없으면 생략이 아니라 노후(사유 "소스 디렉터리 없음")로 본다.
- 전용 단위·통합 테스트 `ImageFreshnessTest`는 라벨을 조작한 임시 이미지를 만든다. 이 이미지에는 `test-run` 라벨을 붙이고 `@AfterAll`에서 `rmi`로 지운다. 이미지 잔존 0도 확인한다.

### 5.8 (삭제, 개정 2)
결함 수정·재검증 루프는 범위에서 뺐다(2.2 비목표). petclinic의 원본만 대상으로 두며, README의 petclinic 안내는 fork `baekchangjoon/spring-petclinic`의 `main`으로 맞추고 빌드 시 SHA를 라벨로 고정한다.

### 5.9 리포트 재실행 (G7)
- 모든 대상을 `buildImages`로 다시 빌드하고(strict 노후 0), 루트 설정으로 `chaosReport`를 실행한다. 렌더링된 리포트의 "기준선 대비 변화" 절이 셀마다 `유지(red→red, pass→pass)` / `신규 red` / `해소(red→pass)` / `신규 셀` / `사라진 셀`을 표시한다. 기준선 red가 다시 red로 검출되는지가 이 절에서 드러난다. 대상 코드를 고치지 않았으므로 `해소`가 나오면 하니스나 환경 쪽 변화로 보고 원인을 조사해 기록한다.

### 5.10 CI (G4)
- `.github/workflows/gate.yml`
  - 트리거: `push`(main), `pull_request`(types: opened, synchronize, reopened, labeled), `workflow_dispatch`.
  - 실행 환경: `ubuntu-latest`, Temurin JDK 21.
  - 체크아웃: 하니스 `path: spring-chaos-harness`, petclinic `path: spring-petclinic`. 작업 디렉터리는 `spring-chaos-harness`(sibling 관계 성립).
  - 단계: `./gradlew buildImages test -Pchaos.config=config/ci-public.yaml -Pchaos.strictImages=true` → `verifyGateCoverage` → `docker ps -a --filter label=test-run` 0 확인.
  - tainted job: `TAINTED_READ_TOKEN`이 있으면 5개 레포를 sibling 경로에 체크아웃하고 루트 설정으로 게이트를 실행한다. 없으면(fork PR 포함) job summary에 "tainted 게이트 건너뜀: 시크릿 없음"을 남긴다.
  - `chaosReport` job: `workflow_dispatch`(입력 `report=true`) 또는 PR 라벨 `run-report`로 실행한다(5.14-20). 산출물(`build/chaos/**`, 렌더링 리포트)은 artifact로 올린다.
- `sonar.yml`은 JDK 21로 맞춘다.
- Docker API 버전(`api.version=1.44`)은 CI 첫 실행에서 runner 엔진과 맞는지 확인하고, 맞지 않으면 분기한다(빌더 재량).

### 5.11 문서 드리프트 해소와 자동 점검 (G8)
- 정정: 요구사항 매트릭스의 테스트·태스크명, REQ-010 수용기준, REQ-014~016 행 추가, 축약 표기(`#{a,b}*`)는 풀어 쓴다. `db-chaos-guide.md`의 태스크명을 고친다. README에는 설정 파일, 주입기, CI, quickstart, fork URL을 반영한다.
- `DocDriftTest`(태그 `Unit`, 게이트 포함)
  - 스캔 범위(열거): `README.md`, `docs/db-chaos-guide.md`, 최신 요구사항명세의 매트릭스 표.
  - 제외: `docs/superpowers/specs/**`, `docs/superpowers/plans/**`(역사 기록), 자동 생성물(`docs/reports/**`, `docs/injector-journal/**`, `docs/resilience-gap-report.md`).
  - 인식 규칙: `./gradlew <task>`, 그리고 `…Test` 접미사 + 선택적 `#method` 형태의 백틱 식별자만 본다.
  - 줄 끝에 `<!-- doc-drift:ignore -->`가 있으면 그 줄은 건너뛴다.
  - Gradle 태스크 목록은 `build.gradle`이 `tasks.names`를 `build/chaos/gradle-tasks.txt`에 써서 테스트에 넘긴다. 테스트 클래스·메서드는 테스트 클래스패스에서 리플렉션으로 확인한다.

### 5.12 신규 사용자 검증 (G9)
- README "Quickstart(공개 대상만)":
  1. 사전 요구 확인
  2. 하니스와 fork petclinic clone(sibling)
  3. `./gradlew buildImages test -Pchaos.config=config/ci-public.yaml`
  4. `./gradlew chaosReport -Pchaos.config=config/ci-public.yaml`
  5. 리포트 확인
- 완료 직전, 맥락 없는 서브에이전트가 빈 디렉터리에서 README만 보고 수행한다.
  - 완주의 정의: 게이트 green, 그리고 리포트 파일에 petclinic 셀이 생성됨.
  - 막힌 지점은 README에 반영하고 다시 시도한다.
  - 기록은 `docs/onboarding-check-2026-11.md`에 남긴다.

### 5.13 요구사항·기존 REQ 영향
- 새 요구는 새 파일 `docs/superpowers/requirements/2026-11-30-config-injector-requirements.md`에 **REQ-017부터** 정의한다(ID 재사용 금지).
- 기존 명세의 영향받는 REQ는 그 파일 매트릭스에서 "개정" 표시와 함께 새 수용 테스트를 가리키게 고친다.

| 기존 REQ | 변경 | 처리 |
|---|---|---|
| REQ-001 | "6서비스" → 설정의 대상 전부 | 개정 |
| REQ-002/003/004/009 | 대상이 `infraOnly(PG/MYSQL)` × 주입기로 바뀜 | 개정 |
| REQ-005 | 비공개 COMMUNITY → `infraOnly(MYSQL)` | 개정 |
| REQ-006a~f, 014~016 | `Faults` → SPI 경유, 셀에 주입기·배선 추가 | 개정 |
| REQ-007 | 유지 + `N/S`/`N/A`/`INVALID` 분리 추가 | 개정 |
| REQ-008 | 셀 스키마·수명 모델 변경(병합 저장소 + 렌더링) | 개정 |
| REQ-010 | 옛 태스크명 → `chaosReport`, 게이트에 `Unit` 태그 추가 | 개정 <!-- doc-drift:ignore --> |
| REQ-011 | 유지 | 유지 |
| REQ-012 | 스크립트 → `buildImages` | 개정 |
| REQ-013 | 컨테이너 + 주입 잔존·이미지 잔존 | 개정 |

### 5.14 개정 3 보강 (요구사항명세 리뷰 역전파)
1. **공개 설정 내용**: 대상 petclinic. 주입기는 toxiproxy와 docker-pause다. runs는 다음과 같다.
   - toxiproxy DB 기본 시나리오(S1·S2·S3·S4·S5·S6)
   - toxiproxy·docker-pause DB `[S1, S1b, S2, S3, S5]`
   - docker-pause DB `[S1b]` + `wiring: {DB: direct}`
   - INSTANCE `[petclinic]`
   - KAFKA/REDIS 대상은 없다.
2. **배선 지정**: `runs[].wiring`은 `{DB|REDIS: direct|proxied}`이며 생략 시 `proxied`다. KAFKA에 `direct`를 쓰면 의미 검증 오류다.
   - `runs[].injectors`는 domains에 DB/KAFKA/REDIS가 있으면 필수다. INSTANCE만 있으면 지정할 수 없다.
3. **셀 키와 시나리오 ID**: 키는 `injector|wiring|domain|service|scenarioId`다.
   - `scenarioId`는 `S1`, `S1b`, `S2`~`S6`, `K1`, `K2`, `I1`~`I4` 중 하나이고, 표시 라벨(`S1 down` 등 기준선 표기 유지)은 별도 필드다. S1b 라벨은 `S1b down-blackhole`이다.
   - SPI 밖 셀은 injector·wiring을 고정한다: S6은 `jdbc-side`/`direct`, INSTANCE는 `docker-api`/`n/a`. S4·K2는 실행 주입기와 배선을 따른다. K1은 주입이 없지만 셀에는 그 단위의 주입기·배선을 그대로 기록한다(키 안정성).
   - 기준선 이관은 라벨의 첫 토큰을 ID로 정규화한다. 출처 고정값은 `wiring`(위 규칙, 나머지는 `proxied`), `imageId=unknown`, `sourceRev=unknown`, `timestamp=2026-08-10T00:00:00Z`다.
   - `source.dir`가 없는 대상의 `sourceRev`는 이미지 라벨 값이고, 라벨도 없으면 `unknown`이다.
4. **기준선 비교 원본**: 불변 스냅샷 `docs/reports/baseline-2026-08-10.json`(이관기 산출, 이후 수정 금지)이다. 병합 저장소가 아니다. 렌더링 시 다음 전이 표로 분류한다. 현재 설정 외 대상(숨긴 셀)은 변화 절에서 뺀다.

   | 기준선 \ 현재 | PASS | RED | NS | NA | INVALID | 없음(계획에 있으나 아직 미실행) | 없음(현재 계획에 없음) |
   |---|---|---|---|---|---|---|---|
   | PASS | 유지(pass) | 신규 red | 판정 불가(N/S) | 판정 불가(N/A) | 판정 불가(INVALID) | 미실행 | 사라진 셀 |
   | RED | 해소 | 유지(red) | 판정 불가(N/S) | 판정 불가(N/A) | 판정 불가(INVALID) | 미실행 | 사라진 셀 |
   | NA | 판정 변경 | 판정 변경 | 판정 변경 | 유지(N/A) | 판정 불가(INVALID) | 미실행 | 사라진 셀 |
   | 없음 | 신규 셀 | 신규 셀 | 신규 셀 | 신규 셀 | 신규 셀 | — | — |

5. **`verifyReport` 태스크**: 게이트 밖이며 `ignoreFailures` 없는 Gradle 태스크다. 사용법은 `./gradlew chaosReport verifyReport`이고, `chaosReport` 뒤에 `mustRunAfter`로 둔다.
   - 입력: 최신 `build/chaos/<runId>/`와 병합 저장소.
   - 검사: K1/K2 skip 메타, S1/S1b 분리, 판정 근거 형식, direct 셀, 시나리오 경계 `verifyClean`, 셀 출처, 저널 요약 생성.
   - 실패 시 non-zero로 끝난다. 검증 로직은 순수 함수로 두고, 픽스처 단위 테스트(태그 `Unit`)로 별도 검증한다.
   - 실행 메타는 `build/chaos/<runId>/meta.json`에 둔다(`skipped[]`, 설정 경로, 하니스 SHA). 렌더링 리포트 머리말에도 요약한다.
6. **빌드 계약 검증 스크립트**: `scripts/verify-build-contracts.sh`는 Gradle 동작 자체를 out-of-process로 검증한다. 게이트 안에서 Gradle을 중첩 실행하지 않기 위해서다. CI와 로컬 모두에서 실행한다.
   - 잘못된 설정 → `test`·`chaosReport`·`buildImages` 모두 non-zero, 그리고 `docs/reports/**`·`docs/resilience-gap-report.md`·`docs/injector-journal/**`의 `git diff`가 비어 있음
   - `verifyGateCoverage`가 기대 클래스 누락을 잡음(임시 설정의 기대 목록에 가짜 클래스를 추가하는 방식)
   - `buildImages` 부분 실패
7. **`verifyGateCoverage` 적용 조건**: `-Ptags`나 `--tests` 필터가 있으면 경고만 하고 생략한다. "실행됨"은 skip이 아닌 testcase가 1건 이상인 것을 말한다.
8. **기본 설정과 env 치환**: `-Pchaos.config`가 없으면 기본은 루트 `chaos-harness.yaml`이고, 지정 파일이 없으면 `validateChaosConfig`가 경로를 담아 실패한다. `${env:NAME}`에 기본값이 없고 환경변수도 없으면 로드 오류다.
   - `source.dir`가 디스크에 없는 것은 설정 오류가 아니라 `buildImages` 단계의 대상별 실패다.
   - `${chaos.*}` 허용 변수: `dep.container`, `dep.host`, `dep.port`, `service.container`, `fault.ms`, `fault.kbps`, `run.id`. 추가로 `kafkaChain.payloadTemplate`에서만 `uuid`(매 발행마다 새 값), `now`(ISO-8601)를 쓸 수 있다.
9. **0건 대상 처리**: 실행 계획상 어떤 도메인의 대상이 0건이면, 해당 시나리오 클래스는 JUnit 인자 0건 오류 없이 skip하고 `meta.json`의 `skipped[]`에 남긴다. 방법은 `allowZeroInvocations` 또는 계획 기반 러너다(빌더 재량).
10. **JDBC 프로브 타임아웃 단위**: MySQL은 `connectTimeout=3000&socketTimeout=3000`(ms), PostgreSQL은 `connectTimeout=3&socketTimeout=3`(초)다.
    - self-test의 `assertTimeoutPreemptively(30s)`는 주입~원복 확인 구간에 적용한다. `infraOnly` 스택 기동은 클래스 단위 `@BeforeAll`이며 포함하지 않는다. 원복 확인 대기 상한은 10초다.
11. **REQ-002(서비스 JDBC 프록시 경유 실증) 유지**: 공개 대상 서비스 스택에서 DB `DOWN_REFUSE` 주입 시 서비스의 `stimulus` 엔드포인트가 baseline과 다른 결과(5xx 또는 타임아웃)를 내는지 보는 게이트 테스트(`ServicePreconditionTest#dbFaultReachesServiceThroughProxy`)를 둔다.
12. **baseline 실패와 미복귀**:
    - 실행 단위의 baseline 확립이 실패하면 그 단위에 계획된 셀을 모두 `INVALID(baseline 실패)`로 기록한다(옛 Assumption skip 대체).
    - 시나리오 경계에서 `verifyClean`=INACTIVE인데 30초 안에 baseline에 복귀하지 못하면, 남은 시나리오를 `INVALID(baseline 미복귀)`로 기록한다(주입기 원복 실패와 근거로 구분).
    - 주입 직후 `verifyActive`=INACTIVE여도 `close`와 `verifyClean`을 수행한다.
13. **노후 판정의 ref 의미**: 다음은 각각 독립 사유다.
    - `revision`이 현재 HEAD SHA와 다름
    - `source.ref`가 있는데 HEAD 브랜치가 그것과 다름(`ref 불일치`)
    - detached HEAD면 라벨 `chaos.ref=detached`(`source.ref`가 있으면 불일치로 판정)
14. **누수 점검 범위**: 각 JVM의 `RUN_ID`를 `build/chaos/run-ids.txt`에 덧붙인다. 스위트 종료 후 그 id 전부에 대해 `label=test-run=<id>` 필터로 컨테이너·네트워크·이미지 0건을 확인한다. CI 단계만 키 단독 필터를 허용한다(러너가 전용이므로).
15. **`build-images.sh` 래퍼 호환**: 인자는 대상 이름(`auth-user`)이다. 옛 이름 `authuser`는 별칭으로 받는다. `PETCLINIC_DIR`는 `${env:PETCLINIC_DIR:-../spring-petclinic}`로 계속 지원한다.
16. **`LeakGateTest` 대상**: 설정의 첫 `public` 대상이다. 없으면 첫 대상을 쓰고 경고를 남긴다.
17. **수용 테스트 표기 규약**: 자동 수용 테스트는 `@DisplayName`에 REQ-ID를 넣는다. 수동·CI 검증 REQ는 매트릭스에 증거(Actions run URL, 커밋 SHA, runId, 기록 문서 절)를 남긴다.
18. **INVALID 사유 목록(개정 4)**: 규칙표의 사유 외에 구현이 다음 사유를 남긴다. 모두 "판정하지 못했다"는 뜻이며 셀이 사라지지 않게 하려는 것이다.
    - `INVALID(스택 기동 실패: <예외>)`: 실행 단위의 스택이 뜨지 않음. 그 단위의 계획 셀 전부.
    - `INVALID(시나리오 실행 오류: <예외>)` / `INVALID(<ID> 실행 오류: <예외>)`: 시나리오 본문 예외. 기록되지 않은 계획 셀 전부(이미 측정한 셀은 유지).
    - `INVALID(주입 후 오류: <메시지>)`: 주입 성공 뒤 확인·측정 단계 예외. 핸들은 원복하고 남은 시나리오는 `INVALID(선행 원복 실패)`. 원복이 성공했더라도 스택 상태를 확신할 수 없어 안전하게 중단하며, 근거 문자열은 원복 실패와 같다.
    - `INVALID(락 주입 오류: <예외>)`: S6 락 획득 실패.
    - `INVALID(소비 체인이 정상 동작하지 않아 K2 판정 불가)`: K1이 red면 K2를 판정하지 않음.
    - INSTANCE도 시나리오 경계에서 baseline에 복귀하지 못하면 남은 시나리오를 `INVALID(baseline 미복귀)`로 남긴다.
19. **K1은 장애를 주입하지 않는다(개정 4)**: K1의 requiredFault는 없다. 저널 원복 확인과 N/S 검사 대상이 아니다. K2는 ScenarioRunner와 같은 주입 규칙(N/S, 주입 실패, 미검증 표식, 원복 실패)을 따르고 저널에 기록한다.
20. **리포트 CI job 트리거(개정 4)**: `workflow_dispatch`는 기본 브랜치에 워크플로가 있어야 동작하므로, PR 라벨 `run-report`로도 실행한다(5.10 보완).
21. **근거 형식(개정 4)**: `HttpProbe.Result.evidence`의 세 형태(응답형 `status=…`, 무응답형 `무한 hang…`, 연결 실패형 `연결 실패[…]`)를 모두 허용한다.


## 6. E2E / 수용 테스트 (외부 루프)
최상위 실행 수준은 "Testcontainers로 띄운 실제 컨테이너를 HTTP/JDBC로 찌르는 out-of-process 블랙박스"다.

| # | 보장할 행위 | 검증 방법 | 자동화 | REQ 후보 |
|---|---|---|---|---|
| E1 | YAML의 대상만 실행된다. 오타·누락·참조 오류는 YAML 경로를 담은 오류로 실패하고, `test`·`chaosReport` 모두 non-zero로 끝나며 리포트 파일은 바뀌지 않는다 | `HarnessConfigTest`(정상, 알 수 없는 키, 필수 누락, 참조 무결성, 치환 규칙, `{{…}}` 리터럴 예시 로드) + 잘못된 설정으로 두 태스크 실행 | 자동 | REQ-017 |
| E2 | 공개 설정만으로 게이트가 green이고, 기대 테스트 클래스가 모두 실행된다 | CI `gate.yml` + `verifyGateCoverage` | 자동 | REQ-018 |
| E3 | Toxiproxy 주입기로 6종 장애·복구·결정성 self-test가 PG·MySQL 양쪽에서 green이다 | `HarnessSelfTest[toxiproxy × PG/MYSQL]` | 자동 | REQ-019 |
| E4 | command 주입기가 `DOWN_BLACKHOLE` 주입·verify·원복을 수행하고, 미지원 종류는 `UnsupportedFaultException`을 낸다 | `HarnessSelfTest[docker-pause]` | 자동 | REQ-020 |
| E5 | 미지원 → `N/S`, 비적용 → `N/A`, 주입 실패·원복 실패 → `INVALID`. 원복 실패 뒤 같은 실행 단위의 남은 시나리오는 실행되지 않고 각각 기록된다 | 실패를 강제하는 테스트 주입기로 단위 검증 + `verifyReport` | 자동 | REQ-021 |
| E6 | S1b(블랙홀)가 toxiproxy·docker-pause에서 같은 판정식으로 기록된다(같은 장애 의미, 다른 도구) | `chaosReport`(ci-public) 후 `verifyReport` | 자동 | REQ-022 |
| E7 | 기준선 이관과 병합 저장소 → 렌더링이 왕복에서 정보를 잃지 않는다. 숨긴 셀 수와 verdict별 합계가 정확하다 | `GapReportTest`(기준선 픽스처, write→load 동일성) | 자동 | REQ-023 |
| E8 | 노후 조건 5종을 감지하고, strict이면 실패한다. 테스트 이미지 잔존은 0이다 | `ImageFreshnessTest` | 자동 | REQ-024 |
| E9 | 기준선 대비 변화 절이 셀 단위 분류(유지/신규 red/해소/신규 셀/사라진 셀)를 정확히 생성한다 | `GapReportTest`(기준선·현재 픽스처) + 재실행 리포트 확인 | 자동 | REQ-025 |
| E10 | 문서가 참조하는 태스크·테스트가 실재한다 | `DocDriftTest` | 자동 | REQ-026 |
| E11 | (a) 시나리오마다 원복 직후 스택이 살아 있는 동안 `verifyClean`이 통과하고, (b) 스택 종료 후 `test-run` 컨테이너·이미지 잔존이 0이다 | `LeakGateTest` 확장 + CI 누수 단계 | 자동 | REQ-027 |
| E12 | `customize` 확장점이 동작한다(사이드카 추가·env·컨테이너 ID 전달·정리). `directWiring(DB)` 셀이 생성된다 | `SidecarProbeInjector` self-test + `chaosReport` 셀 확인 | 자동 | REQ-028 |
| E13 | 외부인이 README quickstart를 완주한다 | 맥락 없는 서브에이전트 + `docs/onboarding-check-2026-11.md` | 수동 | REQ-029 |
| E14 | 이미지 빌드가 설정 하나를 근거로 수행되고, 부분 실패 시 실패 목록과 함께 non-zero로 끝난다 | `buildImages` 실행(존재하지 않는 dir 포함 설정) | 자동 | REQ-030 |

**완료 정의**
- E1~E14가 모두 통과해야 한다.
- 기존 REQ-001~016(5.13 개정 반영)이 green이어야 한다.
- 새 요구사항명세의 매트릭스가 대상(Must + 미연기 Should) 기준 100%여야 한다.
- 누수 게이트가 0이어야 한다.

## 7. 빌더 재량
- 클래스·패키지 이름, YAML 필드의 세부 이름(의미는 5.2 표로 고정), 내부 리팩터링 범위.
- 저널·리포트 Markdown의 세부 형식, `runId` 형식.
- CI의 Docker API 버전 분기, 캐시 전략.

## 8. 위험과 반론
- **SPI 조기 일반화**: 2단계의 앱 내부 주입(Chaos Monkey for Spring Boot)과 JVM attach(ChaosBlade)는 "의존성 경로"가 아니라 "메서드" 단위로 주입한다. 완화책은 두 가지다. `InjectionPoint`·`customize`를 1단계에서 테스트로 실증하고(E12), 2단계 첫 작업으로 SPI를 명시적으로 재검토한다.
- **Toxiproxy 상시 경유가 비교를 오염**할 수 있다. 완화책으로 `directWiring`(DB·REDIS)과 셀의 `wiring` 열을 둔다. Kafka direct 배선은 2단계 과제다.
- **HOST 주입(2단계 `tc` 등)의 잔존**은 컨테이너 라벨 기반 누수 게이트로 잡히지 않는다. 2단계에서 HOST 주입기용 원복 게이트(`verifyClean`의 호스트 측 구현과 스위트 종료 시 점검)가 필요하다.
- **CI 시간**: 공개 게이트만으로 수 분이 걸리고, tainted를 포함하면 10분 이상이다. `chaosReport`는 수동 job으로 분리했다.
- **command 어댑터의 보안**: 설정 파일이 임의 명령을 실행한다. 신뢰 경계 안의 테스트 도구임을 README에 명시하고, argv 배열과 치환 화이트리스트로 위험을 줄인다.
- **리뷰 공백**: 3벤더 리뷰 중 GPT 슬롯은 kiro 월 사용량 한도로 `gpt-oss-120b`로 대체됐고, 그 결과는 대부분 "미구현 = 결함"이라는 오판이라 기각했다. 실질 리뷰는 Claude Fable과 Gemini 4 Argon 두 벤더다.

## 부록 A. 리뷰 반영 내역
| 출처 | 지적 | 처리 |
|---|---|---|
| Fable I1 | `chaosReport`의 `ignoreFailures`가 설정 오류를 은폐 | 반영: `validateChaosConfig` 태스크 분리(5.2), E1 확장 |
| Fable I2 | 리포트 전체 재작성으로 메타·변화 절과 충돌 | 반영: 병합 저장소 + 렌더링 수명 모델, 기준선(5.6) |
| Fable I3 | 신규 테스트가 게이트 태그에서 누락될 수 있음 | 반영: `Unit` 태그 + `verifyGateCoverage`(5.5) |
| Fable I4 / Gemini I2 | pause는 블랙홀이라 S1과 의미가 다르고, self-test가 무한 대기 | 반영: `DOWN_REFUSE`/`DOWN_BLACKHOLE` 분리, S1b, 프로브 타임아웃(5.3·5.4·5.5) |
| Fable I5 | 치환 문법과 `{{…}}` 충돌 | 반영: `${chaos.*}`/`${env:*}`/`$${`(5.2) |
| Fable I6 / Gemini I1 | `verifyActive` boolean과 3상태 모순, INVALID 규칙 부재 | 반영: `Verification` enum, `verifyClean`, 규칙표(5.3) |
| Fable I7 / Gemini I5 / 빌더 Q2 | K1/K2·INSTANCE·SPI 밖 시나리오와 runs의 관계 | 반영: 시나리오 카탈로그, 루트 runs, `kafkaChain`(5.2·5.4) |
| Fable I8 / Gemini I7 | Toxiproxy 소유권, `StackSpec`/`StackContext` 미정의 | 반영: 스택 소유 고정, 최소 계약 나열(5.3) |
| Fable I9 / Gemini I7 | `selfTest` 키 미정의, infraOnly 범위 모호 | 반영: 키 삭제, 테스트별 스택 표(5.5) |
| Fable I10 / Gemini I3 / 빌더 Q4·Q6 | 경로 기준, ref, jar 산출물, dirty 판정 | 반영: 루트 기준 경로, `source.ref`·`artifact`, 노후 5조건(5.2·5.7) |
| Fable I11 | CI sibling 체크아웃 불가, fork와 upstream 혼동 | 반영: path 체크아웃, fork 고정, 트리거(5.10) |
| Fable I12 / Gemini I8 | DocDriftTest의 태스크 조회 수단과 제외 범위 | 반영: tasks 파일, 열거 범위, ignore 마커(5.11) |
| Fable I13 | 완료 정의 범위와 기존 REQ 영향 | 반영: REQ-001~016, 영향표, REQ-017~(5.13·6) |
| Fable I14 / Gemini I4 | verdict 파생 방식으로는 N/S·INVALID가 red로 퇴화 | 반영: `Verdict` 명시 저장, verdict별 합계(5.6) |
| Fable I15 | Jackson 기본값 묻힘, 참조 무결성 | 반영: 필드 표, Jackson 엄격 설정, 의미 검증(5.2) |
| Fable I16 / 빌더 Q5 | 저널이 게이트마다 커밋 파일을 오염 | 반영: 원자료 build/, docs는 chaosReport 요약(5.6) |
| Fable I17 | `customize`/`directWiring`이 검증되지 않은 확장점 | 반영(안 b): `SidecarProbeInjector`, direct 셀(5.3, E12). Kafka direct는 비목표 |
| Fable I18 | 프로세스 수명, E11 검증력 부족 | 반영: 강제 종료·리다이렉트·재시도, E11 분할(5.3·6) |
| Fable I19 / Gemini I6 | env만으로 강화 가능, URL은 env가 덮어씀 | 개정 1에서 반영했다가 개정 2에서 철회: 결함 수정은 이 도구의 일이 아님(사용자 결정). G6·5.8·강화본 대상 삭제 |
| Fable I20 | 셀 수 표기, 외부 문서 참조, 속성명 혼재 | 반영(1.1·1.2·3) |
| Fable I21 | E8 이미지 정리, E9 합격식, 자동/수동 구분 | 반영: 6장 표의 자동화 열, `verifyReport`(5.7). E9는 개정 2에서 기준선 비교로 교체 |
| 빌더 Q1 | 스택 단위와 `customize` 병합 | 반영: (대상 × 주입기)당 스택 1개, SPI 밖 도메인은 대상당 1회(5.3) |
| GPT-OSS I1~I10 | 클래스·파일이 아직 없다는 지적, 공식 스키마 파일 요구 | 기각: 설계 문서 단계에서 미구현은 결함이 아님. 스키마는 5.2 필드 표와 검증 단계로 충분하고, 별도 JSON Schema 파일은 이중 관리라 두지 않음 |
