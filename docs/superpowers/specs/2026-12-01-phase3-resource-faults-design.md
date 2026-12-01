# 3단계 설계: 자원 장애 도구 비교와 비교 범위 확장

- 상태: rev 3.6 (2026-12-02). rev 1 → rev 2: 3-벤더 리뷰(Claude Fable 5.2, GPT 5.6 Sol, GLM-5) 반영. rev 2 → rev 3: 바뀐 부분 재리뷰(Fable)와 추가 spike(§11) 반영. rev 3.1·3.2: 요구사항명세 리뷰에서 역전파된 계약(§10.2, §10.3). rev 3.3: 구현 중 역전파(§10.4). rev 3.4: 문서 태스크에서 정정(§10.5). rev 3.5: 구현 리뷰 반영(§10.6). rev 3.6: CI 결과로 pumba-stress에 `--inject-cgroup`(§10.7). 처리 내역은 §10.
- 선행 문서: `2026-11-30-tool-comparison-design.md`(2단계, rev 3), `2026-11-30-config-and-injector-spi-design.md`(1단계)
- spike 기록: `docs/tool-comparison/spike-2026-12-01.md`
- 대상 코드 결함은 고치지 않는다(1·2단계와 같다).

## 1. 의도

2단계 비교는 네트워크·의존성 계층 도구만 다뤘다. 그래서 선택 가이드에 아래 근거가 없다.

1. **자원 장애(CPU 포화, 메모리 압박)를 어떤 도구로 낼지.** ChaosBlade가 강한 영역인데 데이터가 없다(2단계 결정 D-9로 미룸).
2. **판정 경계에 걸리지 않는 지연 비교.** S2(3초)는 petclinic에서 쿼리 약 13회 × 3초로 응답이 39~40초가 돼 40초 판정 경계에 걸렸다(D-30).
3. **앱 내부 도구가 petclinic(Boot 4) 밖에서도 같은 결과를 내는지.** 선택 가이드의 앱 내부 도구 결론은 petclinic 하나에서 나왔다(D-6).

여기에 2단계에서 Could로 남긴 auth-user(Redis) 교차 비교 실행(REQ-103)을 더한다.

성공 기준: 위 세 질문 각각에 비교 매트릭스 셀(3회 반복, INVALID 0, `verifyReport` OK)과 선택 가이드 문장이 생긴다.

## 2. 목표 · 비목표 · 반목표

목표
- G1. 서비스 컨테이너 자체를 장애 대상으로 하는 SPI 도메인 `SERVICE`와 자원 시나리오 R1(CPU 포화)·R2(메모리 압박)를 추가한다.
- G2. R1·R2를 같은 판정식으로 도구별로 돌린다. R1은 4종: 쉘 기준 도구(`shell-stress`), ChaosBlade cpu(`chaosblade-res`), stress-ng(`stress-ng`), Pumba stress(`pumba-stress`). R2는 chaosblade-res를 뺀 3종이다(ChaosBlade mem은 N/S, rev 3.3 §10.4).
- G3. DB 300ms 지연 시나리오 S8을 추가하고 2단계 지연 도구 6종으로 돌린다.
- G4. 앱 내부 도구(CM4SB, ChaosBlade JVM)를 tainted community(Boot 2.7·MySQL)와 analytics(Boot 3.4·PostgreSQL)에 적용해 S0·S2·S4·S7·S8을 비교한다.
- G5. auth-user Redis 교차 비교를 실행해 매트릭스에 남긴다(REQ-103 종결).
- G6. 결과를 매트릭스·사용 특이 사항·선택 가이드·결정 기록에 반영한다.

비목표
- 기존 I1~I4를 SPI로 옮기는 것. 기준선 셀 키·판정이 그대로여야 하므로 docker-api 경로에 남긴다. 새 시나리오는 혼동을 피하려고 `I`가 아닌 `R`(resource) 접두사를 쓴다.
- 디스크 I/O·프로세스 kill 도구 비교. 대상 앱이 디스크를 쓰지 않고, kill은 I2와 같다.
- tainted 5개 전부에 앱 내부 도구 적용. Boot 라인(2.7/3.4)과 DB 드라이버(MySQL/PostgreSQL) 조합을 대표하는 2개로 질문 3에 답한다.

반목표(이렇게 되면 실패)
- 도구가 성공을 보고했는데 실제 부하가 없는 셀이 PASS로 남는 것. 자원 장애 확인은 도구 자기 보고가 아니라 하니스 밖 관측(`docker stats`)으로 한다(§5.4).
- 기존 기준선(`gap-cells.json`)과 1단계 루트 리포트의 셀·판정·`skipped` 목록이 바뀌는 것.
- 컨테이너 자원 제한이 원복되지 않은 채 다른 셀이 같은 컨테이너에서 측정되는 것.

## 3. 제약

- 1·2단계 제약을 그대로 따른다. 대상 코드 수정 금지, 셀 키 호환, 누수 게이트, strict 이미지 게이트, tools.lock 체크섬 고정이다.
- 자원 장애는 **제한이 걸린 컨테이너**에서만 의미가 있다. spike에서 제한 없는 컨테이너는 호스트 10코어를 다 써도 응답이 3배 안쪽이었고, `--cpus 1`에서는 25~40배가 됐다.
- 제한은 JVM 기동 **뒤에** `docker update`로 건다. JVM은 제한 전 코어 수·메모리 기준으로 스레드 풀과 힙 상한을 잡은 상태다. 처음부터 제한된 운영 컨테이너와 다르다는 한계를 사용 특이 사항에 적는다. 기동 전에 제한하면 시나리오마다 스택을 새로 올려야 해서 실행 시간이 두 배가 된다.
- CI(GitHub hosted, amd64, 4 vCPU)와 로컬(arm64)이 모두 돌아야 한다. 새 바이너리·이미지는 아키텍처별로 tools.lock에 고정한다(§5.9).

## 4. 접근

| 안 | 내용 | 장점 | 단점 |
|---|---|---|---|
| A. SPI 장애 대상에 `SERVICE` 추가 (선택) | `Dependency` 열거형에 `SERVICE`를 더하고, R1·R2를 SPI 시나리오로 둔다 | SPI 시그니처(`supported(Dependency)`, `verifyClean(Dependency)`, `FaultSpec`)가 바뀌지 않는다. 2단계 장치(어댑터, verify, journal, 반복 측정, 비교 저장소)를 그대로 쓴다 | `Dependency`라는 이름이 "장애 대상"을 뜻하게 된다. 배선(StackWiring, ChaosStack)의 Dependency switch에 SERVICE 분기가 필요하다 |
| A'. `FaultTarget` 새 타입으로 일반화 | FaultSpec·FaultInjector 시그니처를 새 타입으로 바꾼다 | 이름이 정확하다 | FaultInjector·CommandInjector·ToxiproxyInjector·journal·self-test 시그니처가 모두 바뀌어 diff가 3~4배다 |
| B. INSTANCE 경로에 도구 분기 추가 | `InstanceFaultScenarioTest`에 도구별 분기를 넣는다 | 국소적이다 | 반복 측정·비교 저장소·journal을 다시 만들어야 하고, 도구 추가가 코드 수정이 된다(1단계 SPI 목적과 반대) |
| C. 별도 스크립트 측정 | 하니스 밖 쉘로 재고 문서에만 남긴다 | 가장 빠르다 | 판정식·누수 게이트·재현성이 없다 |

A를 고른다. A'는 이름 정확성 하나를 위해 SPI 계약 전체를 바꾸고, B·C는 2단계 측정 장치를 버린다. 이름 문제는 `Dependency` Javadoc을 "장애 대상(인프라 의존성 또는 서비스 자신)"으로 고쳐 다룬다(결정 D-31 후보).

## 5. 설계

### 5.1 장애 대상·도메인·장애 종류

| 변경 | 내용 |
|---|---|
| `Dependency.SERVICE` | 서비스 컨테이너 자신. 프록시·배선 대상이 아니다. `StackWiring.alias/proxyPort`는 SERVICE에 예외를 던진다. `ChaosStack.vars(SERVICE)`는 `dep.*` 없이 `service.*`, `run.id`, `stack.id`만 준다. `ChaosStack`의 배선 경로는 SERVICE를 건너뛴다 |
| `Domain.SERVICE` | `viaSpi() == true`, `dependency() == Dependency.SERVICE`. `ScenarioId.defaults(SERVICE)`는 빈 목록이고, `TargetConfig.hasDomain(SERVICE)`는 항상 true다(모든 대상에 서비스가 있다) |
| `FaultKind.CPU_SATURATE` | params `workers`(부하 워커 수). 워커당 부하율은 100% 고정. R1 활성 임계값 80%는 설정 argv 리터럴이다 |
| `FaultKind.MEM_PRESSURE` | params `bytes`(추가로 점유할 바이트), `pct`(대상 호스트 MemTotal 대비 사용률 목표 %. 지금 지원하는 주입기 중 이 값을 쓰는 것은 없다, rev 3.3), `activeMb`·`cleanMb`(관측 임계값, §5.4) |
| `FaultSpec` | 정적 팩토리 `cpuSaturate(int workers)`, `memPressure(long bytes, int pct, long activeMb, long cleanMb)` 추가. argv 치환 변수 `fault.*`의 출처가 `params`뿐이므로(CommandInjector) 네 값을 모두 params에 싣는다. 레코드 구성은 그대로다 |
| journal | SERVICE 대상 행의 `domain` 필드 값은 `"SERVICE"`다 |

배선(wiring):
- `RunPlanner.plan()`은 SERVICE 단위를 `(대상, 주입기, Wiring.NA, SERVICE)`로 만든다. 단위의 wiring 자체가 NA이므로 journal의 wiring도 `n/a`가 되어 `ReportVerifier.rowsFor`의 셀↔journal 매칭이 성립한다.
- `RunPlanner.cellOf`는 SERVICE 셀에 injector = `u.injector()`, wiring = NA를 준다. INSTANCE 분기처럼 injector를 `docker-api`로 고정하지 않는다. 도구 4종의 셀 키가 서로 달라야 하기 때문이다.
- `ScenarioClassSupport.execute`는 SERVICE 단위일 때 스택에 `Map.of(Dependency.DB, Wiring.DIRECT)`를 넘긴다. 프록시가 측정에 끼어들지 않는다.
- 설정의 `wiring.SERVICE`는 ConfigLoader가 거부한다.

기존 동작 보존:
- `RunPlanner.skipped()`는 명시 전용 도메인(SERVICE)을 "대상 0건" 보고에서 뺀다. 루트·ci-public의 `skipped` 목록은 3단계 이전과 같다(요구사항 REQ-115).
- `CommandInjector.supported(dep)`: 자원 종류(CPU_SATURATE, MEM_PRESSURE)는 `dep == SERVICE`일 때만, 나머지 종류는 의존성 대상일 때만 돌려준다.
- `ToxiproxyInjector.supported()`와 `InjectorInfo`의 toxiproxy 지원 집합을 `EnumSet.complementOf(CALL_ERROR)`에서 명시 집합(DOWN_REFUSE, DOWN_BLACKHOLE, LATENCY, RESET, TIMEOUT, BANDWIDTH)으로 바꾼다. 새 FaultKind를 자동으로 지원한다고 광고하지 않게 하기 위해서다. 같은 이유로 `ToxiproxyInjector.inject`의 switch에 `default -> throw UnsupportedFaultException`을 둔다.
- ConfigLoader는 command 주입기가 모든 FaultKind를 선언하도록 강제한다. 2단계 D-10 선례대로 기존 설정 5개(`chaos-harness.yaml`, `config/ci-public.yaml`, `config/compare-petclinic.yaml`, `config/compare-authuser-local.yaml`, `src/test/resources/service-selftest-netem.yaml`)의 command 주입기 전부에 `CPU_SATURATE: unsupported`, `MEM_PRESSURE: unsupported`를 추가한다. 셀 키는 바뀌지 않는다. 새 SERVICE 주입기는 반대로 네트워크 종류 7개를 `unsupported`로 선언한다.
- 새 치환 변수: `${chaos.fault.workers}`, `${chaos.fault.bytes}`, `${chaos.fault.pct}`, `${chaos.fault.activeMb}`, `${chaos.fault.cleanMb}`(§5.4), `${chaos.db.kind}`(§5.7). `Substitution`의 argv 화이트리스트에 추가하고, 범위는 의존성 장애 argv(기존 `fault.ms`와 같은 범위)다. `db.kind`는 스택 범위(훅 argv에서도 쓸 수 있음)다.

### 5.2 시나리오

| ID | 라벨 | 도메인 | FaultSpec | 판정 프로브 | minMet | idealMet |
|---|---|---|---|---|---|---|
| S8 | `S8 latency+300ms` | DB | `latency(DB, 300)` | 15초 | HTTP 응답 | 응답 & 상태 < 500 |
| R1 | `R1 cpu-saturate` | SERVICE | `cpuSaturate(4)` | 15초 | HTTP 응답 | 응답 & 응답 시간 < 1,000ms |
| R2 | `R2 mem-pressure` | SERVICE | `memPressure(bytes, 85, activeMb, cleanMb)` | 15초 | HTTP 응답 & 시도 중 컨테이너 사망 없음 | 응답 & 응답 시간 < 1,000ms |

- 세 시나리오 모두 기본 시나리오 집합에 없다. 비교 설정에서 명시할 때만 돈다(S0·S7과 같은 규칙).
- S8의 300ms 근거: petclinic 약 13쿼리 × 300ms ≈ 3.9초로 15초 경계의 26%다. tainted 대상의 쿼리 수는 아직 측정하지 않았다. 15초를 넘는 대상이 있으면 그 자체가 결과이고, 경계 표식(≥ 90%)이 드러낸다.
- R1 워커 수 4 고정: 도구마다 워커 수가 다르면 강도 차이가 도구 특성인지 워커 수 차이인지 분리할 수 없다. 모든 어댑터가 `${chaos.fault.workers}`를 쓴다(§5.5). 추가 spike(§11)에서 `--cpus 1` 제한 하 응답은 무부하 19~27ms, 워커 2개 81~166ms, 4개 172~360ms, 8개 287~681ms였다. 4개는 무부하 대비 7~18배로, §3이 "의미 없다"고 본 3배 안쪽을 충분히 넘는다.
- R1·R2 idealMet 1,000ms 근거: 워커 4개 최대 360ms의 약 3배다.
- 판정 증거에는 하니스가 판정 프로브 직후 `docker stats`로 한 번 읽은 관측 부하를 덧붙인다(예: `부하 CPU 98%` / `메모리 701/768MB`). 매트릭스 셀 값은 기존 형식(상태, 응답 시간)이고, 관측 부하는 증거 문자열로 싣는다. 스키마 변경을 피하기 위해서다.

### 5.3 자원 시나리오의 시도 순서(경계 규칙)

R1·R2 시도 1회의 순서. 반복 3회는 이 순서를 시도마다 처음부터 돈다.

1. 서비스 상태 기록: `State.StartedAt`, `RestartCount`.
2. 제한 적용: R1은 `throttleCpu(100)`(1코어), R2는 `limitMemory(1024)`. 1024MB 근거: 추가 spike(§11)에서 petclinic의 768MB 제한 하 U0가 491MB로 여유가 277MB뿐이었다. stress-ng 400MB 점유 시 stressor가 OOM-kill되고, 쉘 300MB 점유 시 컨테이너가 죽었다.
3. 제한 하 무부하 측정: 기준 응답 1회와 무부하 사용량 U0(`docker stats` 1회, R2만).
4. R2만: 여유 H = 1024MB − U0. H < 256MB면 시도는 INVALID("제한 하 여유 부족")다. 아니면 `bytes = 0.6 × H`, `activeMb = U0 + 0.6 × bytes`, `cleanMb = U0 + 0.3 × bytes`를 계산해 FaultSpec params에 싣는다. 0.6을 고른 이유: 나머지 0.4 × H(최소 약 100MB)를 판정 중 JVM 할당 증가의 여유로 남겨 부하 프로세스나 PID 1이 OOM-kill되지 않게 하기 위해서다. 예: U0 = 491MB면 H = 533, bytes = 320, activeMb = 683, cleanMb = 587. U0 = 768MB면 H = 256, bytes = 154, activeMb = 860, cleanMb = 814.
5. inject. inject가 예외나 non-zero로 끝나면 먼저 사망 검사를 한다. 사망이면 6과 같이 RED, 아니면 기존 규칙대로 INVALID(주입 실패)다. 도구가 컨테이너를 죽이는 시점이 inject 중인지 뒤인지에 따라 판정이 갈리지 않게 하기 위해서다.
6. 사망 검사: 컨테이너가 멈췄거나 `StartedAt`/`RestartCount`가 바뀌었으면 7·8을 건너뛰고 판정 RED(증거 `컨테이너 사망`)로 기록한 뒤 9로 간다. `State.OOMKilled`는 사망 기준으로 쓰지 않는다. 추가 spike(§11)에서 stressor 프로세스만 OOM-kill되고 PID 1이 살아 있을 때도 `true`가 됐고, 재시작 전까지 남는다.
7. verifyActive. INACTIVE면 기존 규칙대로 INVALID(주입 실패)다. verify 중에 사망했으면 6과 같이 RED로 처리한다(verify 직후 사망 검사를 한 번 더 한다).
8. 판정 프로브 → 관측 부하 1회 → 판정. 프로브 직후에도 사망 검사를 해 R2 minMet에 반영한다. 프로브 직후 관측 부하가 활성 임계값(R1 80%, R2 `activeMb`) 미만이면 그 시도는 INVALID("부하 소실")다. 컨테이너는 살아 있는데 부하 프로세스만 OOM-kill되면, 부하 없는 응답이 PASS로 남기 때문이다(반목표 1). 부하 소실이 반복되면 시나리오 강도(0.6 계수)를 낮추는 조정 대상으로 결정 기록에 남긴다.
9. recover. 컨테이너가 멈춰 있으면 어댑터는 exit 0으로 끝낸다(§5.5 공통 규칙).
10. 컨테이너가 살아 있으면 verifyClean(제한을 유지한 상태). 분모(제한)가 바뀌기 전에 확인하기 위해서다. 사망한 시도는 11의 재기동 뒤에 verifyClean(`expect-clean`)을 실제로 실행해 그 값을 기록한다.
11. 제한 원복: `restoreCpu()` / `restoreMemory()`(완화값 2GiB, 컨테이너가 멈춰 있으면 start). **9~11은 `finally`로 묶여** 주입 실패, verify 예외, 프로브 예외, 인터럽트에서도 실행된다. 제한 원복이 실패하면 기존 "선행 원복 실패" 경로(2단계 REQ-079)를 그대로 따른다: 시도는 중단 시점까지 기록하고, 스택을 버리고, 단위의 남은 시나리오는 INVALID다. finally 안의 recover·제한 원복 전에는 스레드 인터럽트 표식을 잠시 지우고(`Thread.interrupted()`), 끝난 뒤 다시 세운다. CommandInjector가 인터럽트를 다시 세워 두면 recover의 `Process.waitFor`가 즉시 실패하기 때문이다.
11-1. 최종 사망 검사: 판정을 기록하기 직전에 사망 검사를 한 번 더 한다. inject 뒤 어느 시점이든 사망이 관측되면 응답 기반 판정보다 우선해 RED다(사망 검사 > 부하 소실 검사 > 응답 판정).
12. 기준선 복귀 대기: 사망하지 않았으면 30초, 사망 후 재기동이면 120초(I4와 같은 상한).

- journal 계약(사망 경로): 사망한 시도도 시도당 journal 1행을 남긴다. 행에 `died: true`(NON_NULL 직렬화)를 싣는다. verifyActive를 실행하지 못했으면 값은 `UNVERIFIED`다. verifyClean은 재기동 뒤 실제 값이다. `ReportVerifier`는 verifyActive를 검사하지 않으므로(현재 코드) 이 값을 위해 바꿀 것은 없다. verifyClean은 다른 행과 같이 INACTIVE여야 하고, 행 수는 판정 시도 수와 같아야 한다(기존 검사).
- 메모리 원복값이 "제한 없음"이 아니라 2GiB 완화값인 이유: Docker API에서 `memory=0`은 "변경 없음"이다(1단계 `restoreMemory()` 주석). 그래서 SERVICE 단위는 **전용 스택**을 쓰고 끝나면 버린다. 완화값이 다른 도메인 셀로 새지 않는다(RunUnit은 대상·주입기·도메인마다 스택을 띄운다).
- `ScenarioEnv`에 추가하는 메서드: `applyLimit(ResourceLimit)`, `restoreLimit(ResourceLimit)`, `serviceState()`(StartedAt, RestartCount, running, OOMKilled), `observeLoad()`(CPU %, 메모리 MB). `ScenarioRunnerTest`의 가짜 env로 위 순서·예외 경로·사망 경로를 단위 테스트한다.

### 5.4 자원 장애 확인(verify)

- 공용 스크립트 `scripts/injectors/observe-load.sh <cpu|mem> <container> <mode> <threshold>`.
  - `mode = expect-active`: 1초 간격으로 읽고, 임계값 이상이 2회 연속이면 `active`. 벽시계 기한 25초 안에 못 보면 `clean`.
  - `mode = expect-clean`: 임계값 미만이 3회 연속이면 `clean`. 25초 안에 못 보면 `active`.
  - 출력 어휘는 2단계 `lib.sh` 규약(`active | clean`)을 따른다. 컨테이너가 없거나 멈췄으면 `clean`을 출력한다(사망 처리는 §5.3의 하니스가 따로 한다).
  - 임계값: CPU는 제한 대비 %(R1은 80), 메모리는 MB(R2는 `${chaos.fault.activeMb}`/`${chaos.fault.cleanMb}`). 메모리 임계값을 U0 기준 증가분으로 두는 이유: JVM 평시 점유가 이미 높으면 절대 %로는 아무것도 안 한 도구도 `active`가 되고, 원복 뒤에도 `clean`이 되지 않는다.
- verify와 verifyClean이 다른 명령이어야 하므로 `FaultCommandConfig`에 선택 필드 `verifyCleanCommand`(argv)를 추가한다. 기존 `verifyCleanExpect`(기대 출력 문자열)와 이름이 겹치지 않게 했다. 없으면 지금처럼 `verify`를 쓴다. 출력 해석은 기존 verifyClean 경로(2단계 REQ-086)와 같다: exit 0이고 stdout이 `verifyCleanExpect`와 같으면 INACTIVE, 그 밖은 ACTIVE다. `verifyCleanCommand`만 있고 `verifyCleanExpect`가 없으면 설정 오류다. 기존 설정은 그대로 로드된다.
- `verifyMode`는 기존 값 `independent`를 쓴다. 2단계 정의로 "도구 밖에서 관측"이 곧 independent다. 새 열거값을 만들지 않는다.
- 추가 spike(§11)에서 `docker stats --no-stream <컨테이너>` 1회는 0.02초였다. 종료 조건을 횟수가 아니라 벽시계 기한(25초)으로 두므로 호출 지연과 무관하게 25초 + 1회 안에 끝난다. 장애 종류당 하나인 `timeoutSeconds`(inject·recover·verify 공통)는 60초로 둔다.
- 부하 유지 시간 하한은 verify(최대 25초) + 판정 프로브(15초) + 관측·여유 = **60초**다. 시간 제한이 있는 도구(pumba `--duration`, stress-ng `--timeout`)는 120초로 준다. recover가 조기에 끝낸다.

### 5.5 도구 어댑터(SERVICE 도메인)

| 주입기 | CPU_SATURATE | MEM_PRESSURE | 원복 |
|---|---|---|---|
| `shell-stress`(기준) | `docker exec -d`로 `sh -c 'while :; do :; done'`을 워커 수만큼 | `docker exec -d`로 `sh -c 'head -c <bytes> /dev/zero \| tail \| sleep 3600'`. tail이 개행 없는 입력 전체를 버퍼에 쥔 채 sleep에 쓰려다 막혀 점유가 유지된다 | 실행 시 PID 파일(`/tmp/chaos-shell-stress.pids`)에 기록하고 kill |
| `chaosblade-res` | `blade create cpu fullload --cpu-count <workers> --cpu-percent 100` | N/S(rev 3.3). 스크립트에는 `blade create mem load --mode ram --mem-percent <pct>` 경로가 남아 있지만 비교 설정은 `unsupported`로 선언한다 | `blade destroy <uid>`(uid 파일). spike: `--target/--action` 형식의 destroy는 1.8.2에서 실패 |
| `stress-ng` | `stress-ng --cpu <workers> --cpu-load 100 --timeout 120s` | `stress-ng --vm 1 --vm-bytes <bytes> --vm-keep --timeout 120s` | PID 파일로 kill |
| `pumba-stress` | `pumba stress --duration 120s --inject-cgroup --stressors "--cpu <workers> --cpu-load 100"`(rev 3.6) | `--stressors "--vm 1 --vm-bytes <bytes> --vm-keep"` | pumba 프로세스 종료 후 stress 보조 컨테이너 제거(§5.6) |

공통 규칙:
- 2단계 `lib.sh` 규약을 따른다: `inject`/`recover`/`status` 하위 명령, 두 번 원복해도 안전, 실패는 진단 메시지와 함께 non-zero(fail-closed).
- 대상 컨테이너가 멈춰 있거나 없으면 `recover`는 상태 파일을 지우고 exit 0이다. 사망한 컨테이너에 `docker exec`를 시도하다 원복 실패로 번지지 않게 하기 위해서다.
- ChaosBlade와 stress-ng 바이너리는 stack 범위 `prepare` 훅에서 대상 컨테이너에 한 번 `docker cp`로 복사한다(2단계 chaosblade-net 방식). inject의 60초 안에 복사 시간이 들어가지 않게 하기 위해서다. 대상 이미지에 `sh`, `head`, `tail`, `sleep`이 있어야 한다. petclinic(`eclipse-temurin:21-jre`)에서는 확인됐다. tainted 대상에는 R1·R2를 돌리지 않는다.
- ~~ChaosBlade `mem load`는 퍼센트만 받고, spike에서 기준이 컨테이너 한도가 아니라 호스트 메모리로 보였다(768MB 컨테이너가 수 초 안에 OOMKilled). 이 동작은 고치지 않고 측정 대상으로 둔다.~~ rev 3.3에서 대체됨: 아래 항목대로 N/S다.
- rev 3.3: 구현 중 측정에서 `--mem-percent`는 호스트 전체 사용률 목표로 확인됐다. 바이트 목표를 맞출 수 없어 chaosblade-res의 MEM_PRESSURE는 `unsupported`(N/S)다. R2 측정 도구는 3종이다(§10.4).

### 5.6 Pumba stress 확인 항목(첫 구현 태스크)

Pumba `stress`는 대상 컨테이너의 cgroup을 부모로 하는 stress-ng 보조 컨테이너를 띄운다. 구현 첫 태스크에서 아래를 확인하고 결과를 결정 기록에 남긴다.

1. Docker Desktop(cgroup v2, 로컬)과 GitHub 러너(cgroup v2, CI)에서 동작하는지.
2. `docker stats <대상>`에 보조 컨테이너 부하가 합산되는지(cgroup 부모가 대상이면 합산될 것으로 추정).
3. 보조 컨테이너에 라벨을 붙일 수 있는지. 붙일 수 없으면 2단계 netem 보조 컨테이너처럼 `HelperSweeper`가 stress 이미지와 생성 주체로 찾아 지우는 규칙을 추가하고, 누수 게이트에 `--stress-image` 검사를 더한다.
4. 조기 종료 방법(pumba SIGTERM 시 보조 컨테이너 정리 여부).
5. Pumba 1.6.0의 `--stress-image` 요구 조건. Pumba 문서는 기본 stress 이미지를 `ghcr.io/alexei-led/stress-ng`(`/stress-ng`와 `/cg-inject` 포함)로 적고, `--inject-cgroup`에는 `/cg-inject`가 필요하다고 한다. 바이너리 추출용 `alexeiled/stress-ng`와 같은 이미지라고 가정하지 않는다.

환경별 결과가 갈리면 **CI 기준으로 설정을 고정**한다. CI에서 안 되면 `unsupported`(N/S)로 둔다. CI에서 되고 로컬에서 안 되면 로컬 실행에서는 그 주입기를 run에서 빼는 로컬 전용 설정을 둔다. 차이는 사용 특이 사항에 적는다.

### 5.7 tainted 대상에 앱 내부 도구 적용

- 새 비교 설정은 대상마다 하나씩 둔다: `config/compare-community.yaml`, `config/compare-analytics.yaml`. 주입기의 `toolVersion`·`unit`은 주입기 항목마다 하나다. 한 파일에 두 대상을 넣으면 CM4SB 2.7.2/3.2.2와 JDBC 클래스 차이가 한 값으로 뭉친다. 셀 키에 대상 이름이 들어가 2단계 셀과 충돌하지 않는다. 두 설정의 구성:
  - 대상: community 또는 analytics
  - 주입기: toxiproxy(기준), cm4sb, chaosblade-jvm
  - 시나리오: S0, S2, S4, S7, S8. DB 도메인, 3회 반복
  - 비교 저장소: 2단계와 같은 `docs/reports/compare-cells.json`
- 변형 Dockerfile 4개: `docker/community-{cm4sb,cbjvm}/Dockerfile`, `docker/analytics-{cm4sb,cbjvm}/Dockerfile`. 내용은 spike 기록 §2대로다.
  - CM4SB jar 버전: 2.7.2(Boot 2.7), 3.2.2(Boot 3.4)
  - PropertiesLauncher 클래스: `org.springframework.boot.loader.PropertiesLauncher`(2.7), `...loader.launch.PropertiesLauncher`(3.4)
  - JDK 이미지: 대상 JRE와 같은 메이저(temurin 8-jdk / 23-jdk)
  - `ADD --chmod=755`: tainted 이미지는 `appuser`로 실행된다. 644는 자동 생성된 디렉터리에도 적용돼 CM4SB가 조용히 빠진다.
- 파일 4개를 따로 두는 이유: `VariantConfig`에 build arg를 추가하면 strict 이미지 게이트의 해시 규칙이 바뀐다. 4개면 복제가 더 싸다(결정 D-32 후보).
- ChaosBlade JVM 대상 클래스: `chaosblade-jvm.sh`가 `${chaos.db.kind}`(`mysql` → `com.mysql.cj.jdbc.ClientPreparedStatement`, `postgres` → `org.postgresql.jdbc.PgPreparedStatement`)를 인자로 받는다. 다른 값이면 실패다. `compare-petclinic.yaml`의 chaosblade-jvm argv에도 이 인자를 추가한다. spike에서 쓴 `JDBC_CLASS` 환경 변수 방식은 버린다.
- self-test: 대상별 설정이 따로 있으므로 각 설정의 `selfTestTarget`이 그 대상을 가리킨다. 스키마 변경(`selfTestTargets`)은 필요 없다. `serviceSelfTest`를 설정마다 한 번씩 돌린다(`-Pchaos.config`는 호출당 1개).
- 도구 버전 표기: `RenderComparisonCli`는 지금 주입기 이름마다 `InjectorInfo` 하나만 둔다(`putIfAbsent`). 그래서 cm4sb의 버전(4.0.0/2.7.2/3.2.2)과 unit 문구가 한 값으로 뭉친다. 표 1의 키를 (설정 파일, 주입기)로 바꾸고, 표 1에 "설정" 열을 둔다. 대상별 설정 분리와 합쳐져 대상마다 정확한 버전·unit이 표시된다.

### 5.8 auth-user Redis 교차 비교(REQ-103)

2단계에 있는 `config/compare-authuser-local.yaml`로 로컬 실행한다. 선행 조건은 §5.1의 FaultKind 선언 추가다. 결과가 petclinic DB 셀과 다른 판정을 내는 도구가 있으면 사용 특이 사항에 적는다.

### 5.9 공급망 고정(tools.lock)

| 키 | 값 |
|---|---|
| `stressng.image` | `alexeiled/stress-ng` 다중 아키텍처 다이제스트(정적 바이너리를 `docker create`/`cp`로 꺼낸다) |
| `pumba.stressImage` | Pumba `--stress-image`에 넘길 이미지 다이제스트. `stressng.image`와 별개 키다(§5.6 5번 확인 결과로 정한다) |
| `temurin.jdk8.image`, `temurin.jdk23.image` | tainted cbjvm 변형용 다이제스트 |
| `cm4sb-2.7.2.jar.sha256`, `cm4sb-3.2.2.jar.sha256` | spike에서 Maven Central sha1 대조를 마친 sha256 |
| `spring-instrument-5.3.31.jar.sha256`, `spring-instrument-6.2.1.jar.sha256` | 같다 |

- ChaosBlade 아카이브는 2단계에서 두 아키텍처로 이미 고정돼 있다.
- `ToolsLockTest`의 "파일별 최소 개수" 표에 새 Dockerfile 4개와 새 어댑터 스크립트를 추가한다.

### 5.10 실행 클래스와 리포트

- SERVICE 단위를 소비하는 `@ChaosScenario` 테스트 클래스 `ServiceResourceScenarioTest`를 추가한다. DB·Kafka·Redis·INSTANCE 클래스와 같은 방식이다. 없으면 계획된 R1·R2 셀이 만들어지지 않아 `verifyReport` ①이 실패한다. `@ChaosScenario` 클래스는 `chaosReport`에서만 돌므로 `build.gradle` 게이트 기대 목록(`test` 태스크 결과 대상) 대상이 아니다. 게이트 목록에는 새 단위 테스트 클래스만 넣는다.
- self-test 열거: `SelfTestMode`에 `RESOURCE`(`selfTest: resource`)를 추가한다. `ServiceInjectorSelfTest`는 `service` 모드만, 새 `ResourceInjectorSelfTest`는 `resource` 모드만 열거한다. CPU·메모리 종류를 의존성 스펙과 "비-2xx 증상" 단언으로 검사하는 일을 막기 위해서다. 무동작·PID 1 종료(`docker kill`)·실패 가짜 주입기는 테스트 전용 설정 `src/test/resources/resource-selftest.yaml`에 두고, 테스트가 그 파일을 직접 로드한다. 새 Docker self-test 2개(`ResourceInjectorSelfTest`, `ResourceLimitRestoreSelfTest`)는 `ServiceSelfTest` 태그라 `serviceSelfTest` 태스크와 `compare.yml` self-test 단계에서 돈다. 설정에 `selfTest: resource` 주입기가 없으면 설정 주입기를 열거하는 테스트(REQ-127)만 skip한다. 가짜 주입기 테스트(REQ-128~130)는 `resource-selftest.yaml`을 직접 로드하므로 설정과 무관하게 돌고, petclinic 이미지가 필요하다(rev 3.4).
- `ReportVerifier`: (1) 지원 집합을 셀의 도메인 대상으로 계산한다(SERVICE 셀은 `supported(SERVICE)`, 지금은 `supported(DB)` 하나). (2) 판정 증거 검사(`HTTP_EVIDENCE`)에 S8·R1·R2를 추가하고, 사망 증거 형식 `컨테이너 사망(<단계>)`을 허용한다. (3) 사망 행(`died: true`)도 verifyClean INACTIVE와 행 수 검사를 그대로 받는다는 회귀 테스트를 둔다.
- `ComparisonRenderer` 표 2는 셀의 도메인을 열로 표시한다(도메인 목록 하드코딩 없음, 코드로 확인). SERVICE 셀(R1·R2)은 별도 작업 없이 행으로 나온다. 렌더러 변경은 표 1 "설정" 열(§5.7)과, 주입기 열 순서 목록에 자원 도구 4종을 §5.5 표 순서(`shell-stress`, `chaosblade-res`, `stress-ng`, `pumba-stress`)로 더한 것이다(rev 3.4). 목록에 넣기 전에는 이름순으로 뒤에 붙어 기준 도구가 가운데에 놓였다.
- `ReportVerifier` 비교 검사 ①~⑤는 새 시나리오에도 같이 적용된다.
- 문서 갱신: `docs/tool-comparison/{matrix(생성), usage-notes, selection-guide, decisions, README}.md`. 결정은 D-31부터 번호를 이어 쓴다.

### 5.11 CI

- `compare.yml`의 비교 실행 단계는 바꾸지 않는다. petclinic 설정에 S8·R1·R2가 들어가므로 자동으로 포함된다.
- tainted 저장소는 비공개라 CI에서 체크아웃할 수 없다(REQ-064 시크릿 미등록). 그래서 `compare-community.yaml`·`compare-analytics.yaml`·`compare-authuser-local.yaml` 실행은 로컬 전용이다. README에 명령과 갱신 절차를 적는다.
- self-test 단계 이름("새 주입기 5종")은 주입기 수가 늘어나므로 "서비스 스택 self-test"로 바꾼다. `WorkflowContractTest`에 이 이름을 단언하는 검사를 새로 넣는다.
- 두 누수 검증 단계에 `--stress-image`를 더한다(REQ-153 발동, §5.6 3번). CI 러너는 전용이라 호스트 전역 검사가 다른 실행을 잡지 않는다. `WorkflowContractTest`가 함께 단언한다(rev 3.4). 로컬에서 같은 호스트 전역 검사는 같은 호스트에서 다른 Pumba stress 실험이 돌고 있지 않을 때만 유효하다(rev 3.5).
- 실행 시간 추정: 현재 비교 실행 약 29분(run 46551637596). 추가분은 S8 6도구 × 3회 ≈ 18분, R1 4도구 + R2 3도구(chaosblade-res MEM은 N/S) = 7셀 × 3회 × 약 1.5분 ≈ 32분, self-test 4종 ≈ 6분이다. 합계 약 85분으로 `timeout-minutes: 180`(D-26) 안이다.

## 6. 수용(E2E) 테스트

하니스의 최상위 실현 가능 레벨은 실제 Docker 스택에 대한 out-of-process 실행이다(1·2단계와 같다). 비교 실행 명령의 선행 조건은 다음과 같다: `./gradlew buildImages -Pchaos.config=<설정>` → `serviceSelfTest` → `compareReport`. `compareReport`는 이미지를 빌드하지 않는다.

| 검증 대상 | 테스트 | 레벨 |
|---|---|---|
| SERVICE 주입기 × 종류가 요구사항 REQ-127 기대표대로 동작한다(chaosblade-res MEM은 N/S 확인, pumba-stress는 §5.6 결과에 따름) | `ResourceInjectorSelfTest`(새 클래스, `ServiceInjectorSelfTest`와 분리) | Docker E2E |
| 부하를 만들지 않는 SERVICE 주입기(inject exit 0, 무동작)는 INVALID(verifyActive=INACTIVE)가 된다 | `ResourceInjectorSelfTest#noOpInjectorIsInvalid` | Docker E2E |
| 주입 실패·verify 예외·사망 경로 뒤에도 CPU 쿼터 −1, 메모리 완화값, 컨테이너 running이 확인된다 | `ResourceLimitRestoreSelfTest` | Docker E2E |
| PID 1을 종료시키는 R2 주입도 시도 3개가 RED로 기록되고, INVALID가 없고, 그 실행의 `verifyReport` 위반이 0이다 | `ResourceLimitRestoreSelfTest#deathAttemptsAreRedAndRunVerifies` | Docker E2E |
| tainted 변형 4개에서 cm4sb·chaosblade-jvm이 self-test를 통과한다 | `serviceSelfTest -Pchaos.config=config/compare-{community,analytics}.yaml` | Docker E2E(로컬) |
| petclinic 비교 실행(S8·R1·R2 포함)이 3회 반복, INVALID 0, `verifyReport` OK로 끝난다 | `compareReport -Pchaos.config=config/compare-petclinic.yaml` | E2E(실행 기록, 로컬·CI) |
| tainted 비교 실행이 같은 조건으로 끝난다 | `compareReport -Pchaos.config=config/compare-community.yaml`·`compare-analytics.yaml` | E2E(로컬 실행 기록) |
| auth-user 비교 실행이 같은 조건으로 끝난다 | `compareReport -Pchaos.config=config/compare-authuser-local.yaml` | E2E(로컬 실행 기록) |
| 1단계 루트 리포트의 셀 판정과 `skipped` 목록이 바뀌지 않는다 | 루트 `chaosReport` + `verifyReport` + `meta.json`의 `skipped` 비교 단언, public gate | E2E |
| 누수 0 | `scripts/verify-no-leaks.sh --all-labels --tc-image --stress-image` | 게이트 |

단위·통합 테스트로 확인하는 항목:
- `Dependency.SERVICE`·`Domain.SERVICE`·`ScenarioId` 확장, `RunPlanner`(도구 4종 × R1 셀 키가 서로 다름, 단위 wiring NA = journal wiring, `skipped` 불변)
- `ConfigLoader`: `wiring.SERVICE` 거부, `verifyCleanCommand` argv, `selfTest: resource`, 새 치환 변수
- `ToxiproxyInjector` 명시 지원 집합
- `ScenarioRunner` 자원 시도 순서와 예외·사망 경로(가짜 env): inject 예외 + 사망 → RED, inject 예외 + 생존 → INVALID, 프로브 후 부하 소실 → INVALID, 사망 행 journal 계약
- `ReportVerifier`: 사망 행의 verifyClean 위반 검출, 사망 증거 형식 허용, 대상별 지원 집합
- `observe-load.sh` 파싱(가짜 `docker` 셸)
- 어댑터 인자 조립과 멈춘 컨테이너 recover exit 0
- `chaosblade-jvm.sh`의 `db.kind` 분기
- 렌더러 표 1 "설정" 열

완료 정의: 요구사항명세 매트릭스 100% green(Must + 미연기 Should), 위 E2E 전부 green, 누수 0, 문서 갱신.

## 7. 위험

| 위험 | 영향 | 대응 |
|---|---|---|
| Pumba stress가 cgroup v2에서 동작하지 않거나 라벨을 못 붙임 | 도구 1종 셀이 N/S이거나 정리 규칙 추가 필요 | §5.6 첫 태스크 확인, CI 기준 고정 |
| CI 러너(4 vCPU)에서 1코어 포화가 이웃 컨테이너(MySQL)에 영향 | 판정 흔들림 | 3회 반복과 flaky 표식으로 드러낸다. 판정식은 바꾸지 않는다 |
| `docker stats` 샘플링 지연 | verify 시간 초과 → INVALID | 1회 0.02초 실측, 벽시계 기한 25초, timeout 60초 |
| JVM 평시 메모리가 제한에 가까움 | R2 여유 부족 | 제한 1024MB, H < 256MB면 INVALID. 첫 태스크에서 프로브 전후 무부하 RSS 변동 폭을 재어 0.3 계수(cleanMb)를 검증한다 |
| 제한 후 JVM이 제한 전 기준으로 풀·힙을 잡은 상태 | 운영 환경과 다른 결과 | §3 한계로 사용 특이 사항에 명시 |
| tainted 비교가 로컬 전용이라 재현이 사람 손에 달림 | 결과 갱신 누락 | README에 명령과 갱신 절차 명시 |

## 8. 빌더에게 남기는 것

- 어댑터 쉘의 세부(PID 파일 위치, 바이너리 복사 경로)는 §5.4·§5.5 계약 안에서 자유다.
- `observe-load.sh`의 `docker stats --format` 템플릿은 자유다. 단위 테스트가 가짜 출력으로 검증할 수 있어야 한다.
- `ResourceLimit` 타입 모양(record/enum)은 자유다.

## 9. 결정 기록 후보

- D-31 `Dependency`에 `SERVICE`를 더해 장애 대상으로 쓴다(SPI 시그니처 보존). A' 대비 diff 1/3.
- D-32 tainted 변형은 대상별 Dockerfile 4개(build arg 일반화는 대상이 늘 때).
- D-33 자원 장애 확인은 `docker stats` 기반 independent, 메모리는 U0 기준 증가분.
- D-34 R2에서 컨테이너가 죽으면 RED(INVALID 아님), 원인 해석은 문서가 맡는다.
- D-35 R1 워커 수 4 고정(도구 간 강도 정규화, §11 실측 근거).
- D-37 R2 제한 1024MB, 점유량 = 여유의 0.6, 프로브 후 부하 소실은 INVALID.
- D-38 tainted 비교 설정은 대상마다 하나(도구 버전·unit 정확성).
- D-36 SERVICE 단위는 전용 스택(메모리 완화값 누출 방지).

## 10. 3-벤더 리뷰 처리(rev 1 → rev 2)

리뷰어: Claude Fable 5.2(needs_revision, 17건), GPT 5.6 Sol(needs_revision, 15건). Gemini 슬롯은 Argon 실패로 체인이 넘어가 GLM-5(needs_revision, 8건)가 맡았다. 겹치는 지적은 한 줄로 묶었다.

| 지적 | 처리 |
|---|---|
| SPI 전체가 `Dependency`에 묶여 있어 SERVICE가 통과하지 못함(Fable I1, GPT, GLM) | 반영: §4 A안을 `Dependency.SERVICE`로 바꿔 시그니처 보존, §5.1 계약 표 |
| R2 OOM이 verify/recover에서 INVALID·중단으로 흘러 성공 기준과 충돌(Fable I2, GPT) | 반영: §5.3 사망 검사·finally·멈춘 컨테이너 recover exit 0·120초 대기, §6 E2E 행 |
| 메모리 바이트·임계값이 JVM 평시 점유를 무시(Fable I3, GPT) | 반영: U0 기준 bytes/activeMb/cleanMb, 64MB 하한 |
| FaultKind 추가 시 기존 설정 5개 로드 실패, 치환 변수 화이트리스트 누락(Fable I4, GPT) | 반영: D-10 선례대로 `unsupported` 선언 추가, 변수 범위 명세 |
| `observed` verifyMode 미존재, verify/verifyClean 단일 argv, 출력 어휘(Fable I5, GPT, GLM) | 반영: `independent` 사용, `verifyCleanCommand` argv 추가, 모드 인자, 어휘 `active/clean` |
| 제한 적용·원복 위치와 예외 경로 불명, `limitCpu` 없음(Fable I6, GPT) | 반영: §5.3 번호 순서, finally, `throttleCpu(100)`, ScenarioEnv 메서드 |
| Toxiproxy가 새 FaultKind를 자동 지원으로 광고(Fable I7, GPT) | 반영: 명시 지원 집합, inject default 예외 |
| Domain 추가로 루트 리포트 skipped 변경, wiring 미정의(Fable I8, GPT) | 반영: skipped 제외, wiring `n/a`, 바이트 불변 단언 |
| 기준 도구의 메모리 점유가 유지되지 않음, N 미정, "docker update 기반" 오기(Fable I9, GPT) | 반영: `tail \| sleep` 유지, 워커 수 변수, 이름 `shell-stress` |
| 워커 수가 도구·환경마다 달라 강도 비교 불가(Fable I10) | 반영: workers=2 고정 |
| 관측 부하 수치의 셀 전달 경로 없음(Fable I11, GPT) | 반영: 하니스가 판정 증거 문자열에 싣는다(스키마 불변) |
| self-test 구조·tainted 대상별 self-test·게이트 목록(Fable I12, GPT) | 반영: `ResourceInjectorSelfTest` 분리, `selfTestTargets`, 게이트 목록 |
| §5.9 compare.yml 문장 모순, CI 시간 추정 없음(Fable I13, GPT) | 반영: §5.11 |
| tools.lock 키 누락, InjectorInfo 이름별 단일화, petclinic argv 변경(Fable I14, GPT) | 반영: §5.9 표, 표 1 "설정" 열, argv 변경 명시 |
| E2E 음성 테스트·REQ-103·실패 경로·OOM 경로 누락(Fable I15) | 반영: §6 행 추가 |
| Pumba 확인 항목과 환경별 규칙(Fable I16, GPT) | 반영: §5.6 |
| `I` 접두사 혼동, 5,000ms·300ms 근거(Fable I17, GLM) | 반영: `R1/R2`로 변경, 근거 수치 |
| `compareReport`가 이미지를 빌드하지 않음(GPT) | 반영: §6 선행 명령 |
| `InstanceFaults.restoreMemory()`가 원래 제한이 아닌 2GiB로 설정(GPT) | 반영: 전용 스택(D-36)으로 누출 차단 |
| 새 SERVICE 실행 클래스 부재로 셀 미생성(GPT) | 반영: §5.10 `ServiceResourceScenarioTest` |
| `observe-load.sh`가 구현 태스크에 없음(GLM) | 거절: 설계 문서는 구현 태스크를 다루지 않는다. plan에서 다룬다 |
| 주입기 이름 규칙 혼동(GLM) | 반영: `shell-stress`, `chaosblade-res`의 관계를 §5.5 표로 명시 |
| ComparisonRenderer 하드코딩 의심 문구가 오해 유발(GLM) | 반영: §5.10에서 "하드코딩 없음, 코드로 확인"으로 고침 |
| tainted Dockerfile이 E2E·구현 순서에 없음(GLM) | 반영: §6 tainted self-test 행 |
| S8 파라미터 이름(GLM) | 반영: `latency(DB, 300)`은 기존 `ms` 파라미터를 쓴다 |

### 10.1 rev 2 재리뷰(Fable) 처리

| 지적 | 처리 |
|---|---|
| I1 사망 경로 journal이 `ReportVerifier.cleanOk`와 충돌(critical) | 반영: §5.3 journal 계약(`died`, 재기동 후 verifyClean), §5.10 검사 규칙, §6 위반 0 단언 |
| I2 SERVICE 단위 wiring·셀 키·direct 배선 지점 | 반영: §5.1 plan/cellOf/execute 계약 |
| I3 inject 도중 사망 시 INVALID로 갈림 | 반영: §5.3 5단계 사망 선검사 |
| I4 self-test 열거 분리·가짜 주입기 위치·태그 | 반영: `selfTest: resource`, `resource-selftest.yaml`, 태그(§5.10) |
| I5 `activeMb`/`cleanMb`가 params에 없음 | 반영: 팩토리 시그니처 4인자 |
| I6 workers=2와 spike 근거 불일치 | 반영: 추가 spike(§11)로 workers=4, idealMet 1,000ms |
| I7 게이트 기대 목록 지시가 build.gradle 구조와 어긋남 | 반영: §5.10 문장 교체 |
| I8 verify 타임아웃 산식, 복사 선례 오기 | 반영: 벽시계 25초, timeout 60초, prepare 훅 `docker cp`(chaosblade-net 방식) |
| I9 clamp 경계 모순, cleanMb 여유 | 반영: H ≥ 256MB, 0.6 계수, 경계 예시 |
| I10 프로브 중 부하 소실이 PASS로 남음 | 반영: 프로브 후 관측 미달은 INVALID |
| I11 한 설정 안 대상별 버전·unit, Pumba stress 이미지 가정 | 반영: 대상별 설정 2개, `pumba.stressImage` 별개 키, §5.6 5번 |

## 11. 추가 spike(2026-12-01, rev 3 근거)

petclinic 서비스 컨테이너, macOS arm64.

| 조건 | 결과 |
|---|---|
| `--memory 768m` 하 무부하 사용량 U0 | 491MB |
| `--cpus 1`, 무부하 | 응답 19~27ms |
| `--cpus 1`, stress-ng `--cpu 2` | CPU 100.6%, 응답 81~166ms |
| `--cpus 1`, stress-ng `--cpu 4` | CPU 99.4%, 응답 172~360ms |
| `--cpus 1`, stress-ng `--cpu 8` | CPU 99.0%, 응답 287~681ms |
| 768MB, stress-ng `--vm-bytes 400M --vm-keep` | 사용량 609MB, 응답 정상, `running=true`인데 `OOMKilled=true`(stressor만 OOM-kill) |
| 768MB, 쉘 `head -c 300M /dev/zero \| tail \| sleep` | 컨테이너 사망(491 + 300 > 768) |
| `docker stats --no-stream` 1회 | 0.02초 |

### 10.2 요구사항명세 리뷰에서 역전파한 계약(rev 3.1)

- 제한 원복 실패는 2단계 REQ-079 경로를 그대로 따른다(남은 시도를 채우지 않는다).
- finally의 recover 전 인터럽트 표식 처리.
- 판정 기록 직전 최종 사망 검사와 우선순위(사망 > 부하 소실 > 응답).
- `ReportVerifier`는 verifyActive를 검사하지 않으므로 사망 행 허용 규칙이 필요 없다. 대신 지원 집합을 도메인 대상별로 계산하고, 증거 검사에 S8·R1·R2를 넣는다.
- verifyClean 명령 필드 이름 `verifyCleanCommand`와 출력 해석 규칙.

### 10.3 요구사항 rev 2 재리뷰에서 역전파(rev 3.2)

- 사망 증거 형식 `컨테이너 사망(<단계>)`과 증거 검사 허용.
- verifyClean 해석은 기존(REQ-086) 그대로.
- `CommandInjector.supported(dep)`의 대상별 지원 규칙.
- SERVICE 단위 시나리오 순서 R1 → R2 고정, 사망 뒤 재기동 JVM 한계는 사용 특이 사항에 적는다.
- 자원 self-test는 `selfTest: resource` 주입기가 없는 설정에서 skip.
- 어댑터 PID 파일은 inject마다 다시 쓰고, recover는 cmdline을 확인한 뒤 kill한다.
- 부분 INVALID 처리와 로컬 전용 설정 위치(`config/local/`).

### 10.4 구현 중 역전파(rev 3.3)

- chaosblade-res MEM_PRESSURE는 N/S. blade 1.8.2 `mem load --mode ram --mem-percent P`는 P% 할당이 아니라 호스트 MemTotal 기준 사용률 목표다(컨테이너 한도·절대 바이트 모드 없음). blade가 채울 양을 정확히 어떤 식으로 계산하는지는 확인하지 못했다(측정값은 단순식 "MemTotal × P% − 호스트 사용량"으로 재현되지 않는다). 결과는 호스트 사용량에 따라 0부터 한도 초과까지 달라지고 1% 단위(이 호스트에서 약 320MiB)로만 조절된다. 1% 단위가 R2 바이트 목표(약 320MiB)와 크기가 같아 1024MiB 제한 안에서 목표를 맞출 수 없다. inject 시점에 `/proc/meminfo`에서 P를 계산하는 어댑터도 같은 이유(해상도 부족, 안정적이지 않은 호스트 사용량)로 채택하지 않았다. 측정표는 `docs/tool-comparison/decisions.md` "3단계 확인 기록: ChaosBlade mem-percent". 요구사항 rev 2.2.

### 10.5 문서 태스크에서 정정(rev 3.4)

- 자원 self-test skip 범위: §5.10·§10.3은 두 클래스가 모두 skip한다고 적었다. 구현은 REQ-127(설정 주입기 열거)만 skip하고 REQ-128~130은 `resource-selftest.yaml`로 항상 돈다. 실제 이유: Task 8 시점의 petclinic 비교 설정에는 자원 주입기가 없었다(Task 9에서 더해짐). 두 클래스가 모두 skip했다면 Task 8에서 REQ-128~130을 red/green으로 확인할 방법이 없었다. 요구사항 rev 2.3(REQ-134·137)과 같다. 현재 동작을 유지한다.
  - 대안 1(이미지가 없으면 Assumption skip): petclinic 이미지가 없는 환경에서 REQ-128~130이 조용히 빠져 게이트가 green으로 보일 수 있어 택하지 않았다.
  - 대안 2(설정에 petclinic 대상이 있을 때만 실행): tainted 설정의 `serviceSelfTest`에서 자원 러너 경로가 검증되지 않아 택하지 않았다.
  - 비용: 모든 설정의 `serviceSelfTest`에 REQ-128~130 실행 시간이 더해진다. 로컬 petclinic 실행 기록에서 REQ-128 약 46초 + `ResourceLimitRestoreSelfTest` 약 101초, 합계 약 2.5분이다.
- 표 1~3의 주입기 순서: 자원 도구 4종을 렌더러의 열 순서 목록에 더했다(§5.10).
- `compare.yml` 누수 검증에 `--stress-image`를 더했다(§5.11).

### 10.6 구현 리뷰 반영(rev 3.5)

- chaosblade-res MEM_PRESSURE = N/S를 본문 전체에 맞췄다: §2 G2(R1 4종, R2 3종), §5.1 `pct` 설명, §5.5 표 칸과 옛 "측정 대상으로 둔다" 문장(rev 3.3에서 대체됨 표시), §5.11 실행 시간 추정(7셀), §6 첫 행("N/S 확인").
- §10.5의 skip 범위 근거를 실제 이유(Task 8 시점 petclinic 설정에 자원 주입기 없음)로 고치고 대안 2개와 추가 실행 시간을 적었다. 동작은 그대로다.
- §5.10 열 순서 문장을 과거형으로, §10.5 "표 2"를 "표 1~3의 주입기 순서"로 고쳤다. §6 누수 행은 `--all-labels --tc-image --stress-image`로 확정했다. §5.11에 로컬 호스트 전역 검사의 유효 조건을 더했다.
- §10.4의 mem-percent 설명에서 재현되지 않는 식과 "0 또는 목표의 2배" 표현을 뺐다(decisions.md와 같은 문구).
- 코드 수정(설계 변경 아님, 기존 계약에 맞춤): 최종 검사에서만 사망이 보이면 재기동 뒤 verifyClean을 다시 실행한다(§5.3 10단계, REQ-122). SERVICE 단위는 설정 순서와 무관하게 R1 → R2다(§10.3, REQ-146). JVM 종료 훅 정리도 이 실행 컨테이너가 대상인 Pumba stress 보조 컨테이너를 지운다(REQ-153).

### 10.7 CI 결과 반영(rev 3.6)

- §5.6 2번 확인이 환경에 따라 갈렸다: 기본 모드(대상을 cgroup 부모로 둔 자식 cgroup)의 부하가 GitHub 러너(cgroup v2·systemd 드라이버, CI run 46677508304)에서는 대상 `docker stats`에 합산되지 않았다. "CI 기준으로 고정" 규칙에 따라 N/S로 두는 대신 `--inject-cgroup`(대상 cgroup에 직접 주입, `/cg-inject` 필요)으로 바꿔 두 환경에서 같은 회계를 쓰게 했다(§5.5 표, decisions D-39). CI 확인은 재실행 라벨 run(REQ-140)에서 나온다.
