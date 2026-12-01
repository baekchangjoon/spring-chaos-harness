# 장애주입 도구 선택 가이드

> 근거는 [matrix.md](matrix.md)의 셀(키 `injector|wiring|domain|service|scenarioId`)과 [spike 기록](spike-2026-11-30.md)입니다.
> 대상은 spring-petclinic(Spring Boot 4.0, HikariCP, MySQL) 하나입니다. 다른 앱에서 판정이 같다는 보장은 없습니다.
> 반복하지 않은 셀(n=1)은 방향만 보여 줍니다. 도구 사이의 우열은 반복한 셀(S1b·S2·S4, 3회)과 장애 의미가 같은 셀끼리만 비교했습니다.
> 데이터로 확인하지 않은 판단에는 "추측"이라고 적었습니다.

## 먼저 정할 것: 어떤 장애를 만들고 싶은가

도구를 고르기 전에 "장애를 어디에 거는가"를 정해야 합니다. 같은 "DB 지연 3000ms"라도 거는 단위가 다르면 다른 장애가 됩니다.

| 같은 설정(3000ms 지연) | 판정 요청 응답 시간 | 근거 셀 |
|---|---|---|
| Toxiproxy(프록시, TCP 스트림) | 39.1~39.2초(3회) | `toxiproxy|proxied|DB|petclinic|S2` |
| tc netem(DB netns, 패킷) | 40초 초과(3회). 이전 실행에서는 3회 중 1회가 39.1초로 통과(경계 흔들림) | `netem|direct|DB|petclinic|S2` |
| Pumba(netem) | 40초 초과(3회) | `pumba|direct|DB|petclinic|S2` |
| ChaosBlade network | 40초 초과(3회) | `chaosblade-net|direct|DB|petclinic|S2` |
| ChaosBlade JVM(`executeQuery` 호출마다) | 39.2초(3회) | `chaosblade-jvm|direct|DB|petclinic|S2` |
| CM4SB(Repository 호출마다) | 3.0초(3회) | `cm4sb|direct|DB|petclinic|S2` |

- 네트워크 계층 도구는 DB 로 오가는 패킷마다, ChaosBlade JVM 은 쿼리 실행마다 지연을 넣으므로 요청 한 번에 쿼리가 여러 번이면 지연이 곱해집니다. petclinic `/owners`는 쿼리를 약 13번 실행합니다(spike: `executeQuery` 3초 지연 → 39초).
- S2 판정 프로브는 40초입니다. 네트워크 계층 도구들의 응답이 이 경계(39~42초)에 걸려 **판정이 도구의 미세한 지연 방식에 따라 갈렸습니다**. 같은 앱 동작인데 Toxiproxy 는 PASS, Pumba·ChaosBlade network 는 RED 입니다. 경계 근처 판정은 도구 비교 근거로 쓰지 않습니다(⏱ 표식).
- **권장**: "DB 가 느릴 때 앱이 어떻게 되는가"를 사용자 관점 응답 시간으로 보려면 지연 크기를 판정 프로브보다 충분히 작게(예: 100~500ms) 잡고 쿼리 횟수를 곱해 예상 응답 시간을 먼저 계산합니다(추측 — 이번 실행은 3000ms 한 값만 쟀습니다).

## 상황별 추천

### 1. 연결이 거부되는 DB(연결 거부, 리셋)를 재현하고 싶다

- **Toxiproxy** 또는 **tc/iptables(netem)**. 이번 비교에서 연결 거부(S1)·리셋(S3)·복구(S5)를 만들 수 있었던 도구는 이 둘뿐입니다(`pumba`·`chaosblade-net`·앱 내부 도구·`docker-pause`는 NS).
  - 근거: `toxiproxy|proxied|DB|petclinic|S1`, `netem|direct|DB|petclinic|S1`, `toxiproxy|proxied|DB|petclinic|S5`, `netem|direct|DB|petclinic|S5`.
- 둘의 차이: iptables 는 "새 연결 거부"와 "흐르던 연결 리셋"을 같은 규칙(REJECT tcp-reset)으로만 만듭니다. 둘을 구분해서 보려면 Toxiproxy 를 씁니다(`netem` 의 S1·S3 은 † 표식).
- Toxiproxy 는 서비스가 프록시를 거치도록 배선을 바꿔야 합니다. 운영과 같은 직결 경로를 유지해야 하면 netem 을 씁니다(대신 컨테이너 netns 진입 권한 `NET_ADMIN`이 필요).

### 2. DB 가 응답하지 않는(블랙홀) 상황을 재현하고 싶다

- 네트워크 계층 도구 4종(Toxiproxy, netem, Pumba, ChaosBlade network)과 `docker-pause` 모두 만들 수 있었고, 판정은 3회 모두 같았습니다(전부 RED, 15초 무응답).
  - 근거: `toxiproxy|proxied|DB|petclinic|S1b`, `netem|direct|DB|petclinic|S1b`, `pumba|direct|DB|petclinic|S1b`, `chaosblade-net|direct|DB|petclinic|S1b`, `docker-pause|proxied|DB|petclinic|S1b`.
- 실패 단계는 도구마다 다릅니다: iptables DROP·Pumba loss·ChaosBlade drop 은 패킷을 버리고, Toxiproxy timeout toxic 은 연결은 받은 뒤 데이터를 흘리지 않으며, `docker pause`는 DB 프로세스 전체를 멈춥니다. 15초 판정에서는 결과가 같았지만, 판정 프로브를 길게 하면 갈릴 수 있습니다(spike 에서 DROP 이 30초 500 과 45초 무응답으로 갈림).
- 가장 적은 준비로 쓰려면 `docker pause`(명령 1줄, 추가 이미지 없음). 대신 DB 전체가 멈추므로 "특정 포트만" 같은 범위 조절은 못 합니다.

### 3. 앱 코드 경로에서 의존성 예외(호출 실패)를 재현하고 싶다

- 앱 내부 도구만 가능합니다: **CM4SB**(Spring Repository 예외), **ChaosBlade JVM**(JDBC 메서드 예외). 네트워크 계층 도구는 S7 이 모두 NS 입니다.
  - 근거: `cm4sb|direct|DB|petclinic|S7`, `chaosblade-jvm|direct|DB|petclinic|S7`(둘 다 즉시 500).
- Spring Boot 앱이고 actuator 를 열 수 있으면 CM4SB 가 쉽습니다(HTTP 로 켜고 끔). Spring 이 아니거나 앱 설정을 못 바꾸면 ChaosBlade JVM(실행 중 JVM 에 attach)을 씁니다. 다만 JRE 이미지에서는 attach 가 안 되어 JDK 런타임이 필요했습니다.

### 4. 커넥션 풀 고갈(느린 DB + 동시 요청)을 재현하고 싶다

- **CM4SB 로는 재현되지 않았습니다**: 15요청 모두 2.1초 안에 응답(`cm4sb|direct|DB|petclinic|S4`). Repository 메서드 앞에서 지연이 걸려 커넥션을 쥐지 않기 때문으로 보입니다(추측 — 원인은 코드 경로로 확인하지 않았습니다).
- **ChaosBlade JVM** 은 커넥션을 쥔 채 지연하므로 풀이 고갈되고 결과가 3회 모두 같았습니다(응답 10/15, `chaosblade-jvm|direct|DB|petclinic|S4`).
- 네트워크 계층 도구도 고갈을 만들지만 응답 수가 시도마다 흔들렸습니다(2~10/15, ⚠ 표식). Toxiproxy 6~10/15, netem·ChaosBlade network 2~6/15, Pumba 5~7/15.
- **권장**: 풀 고갈을 결정적으로 재현하려면 ChaosBlade JVM. 네트워크 계층 도구로 할 때는 반복 측정을 전제로 합니다.

### 5. 장애가 끝난 뒤 복구를 검증하고 싶다

- 복구 시나리오(S5)는 연결 거부 장애를 쓰므로 Toxiproxy·netem 만 측정됐습니다(둘 다 30초 안에 복귀). 다른 도구의 원복 동작은 매 시나리오의 원복 확인(표 3 "원복 확인 실패")과 서비스 self-test 로 확인했습니다.
- 원복 책임이 도구 프로세스에 묶인 도구(Pumba: `--duration` 만료 또는 SIGTERM 때 원복)는 그 프로세스가 비정상 종료하면 장애가 남을 수 있습니다(추측 — SIGKILL 경로는 실험하지 않았습니다). 하니스는 스택 종료 시 보조 컨테이너를 정리하지만 tc qdisc 자체를 되돌리지는 않습니다.

### 6. 실험을 선언적으로 정의하고 결과를 남기고 싶다

- **Chaos Toolkit** 은 장애를 직접 만들지 않고, 정상 상태 가설·장애 주입·롤백을 JSON 실험으로 묶어 실행합니다. 이번 비교에서는 CM4SB·Toxiproxy 를 HTTP 로만 호출했습니다(표 4).
- 실험 3개 결과(표 4): 3초 지연은 `completed`(가설 통과), 예외는 `deviated`, 프록시 비활성은 `failed`(가설 프로브 타임아웃을 CTK 는 실패로 기록). 하니스 판정과 같은 축이 아닙니다.
- 가설이 "응답 200" 하나라서 "느리지만 성공"과 "빠른 실패"를 구분하지 못합니다. 하니스처럼 최소/이상 기준을 나눠야 하면 가설 프로브를 여러 개 쓰거나 하니스 판정을 그대로 씁니다.
- 롤백은 기본으로 가설이 깨질 때만 실행되므로 `--rollback-strategy always`를 줍니다.
- 결과는 저널의 `status`가 아니라 `deviated` 필드로 판단합니다(가설이 깨져도 `status`는 `completed`). 장애를 건 뒤 몇 초 기다리고 가설을 확인합니다 — Toxiproxy 프록시를 끈 직후에는 열린 풀 커넥션이 요청 1건을 더 처리했습니다([usage-notes](usage-notes.md) Toxiproxy·Chaos Toolkit 절).

## 요약 표

| 목적 | 1순위 | 대안 | 피할 것 |
|---|---|---|---|
| 연결 거부·리셋 구분 | Toxiproxy | netem(구분 불가) | Pumba, ChaosBlade network(거부 없음) |
| 운영과 같은 직결 경로 유지 | netem | ChaosBlade network | Toxiproxy(배선 변경 필요) |
| 블랙홀 | 아무 네트워크 계층 도구 | docker pause | 앱 내부 도구(불가) |
| 의존성 예외 | CM4SB(Spring) | ChaosBlade JVM | 네트워크 계층 도구(불가) |
| 커넥션 풀 고갈 | ChaosBlade JVM | 네트워크 계층 + 반복 측정 | CM4SB(재현 안 됨) |
| 사용자 체감 지연(쿼리 횟수 무관) | CM4SB | — | 네트워크 계층(쿼리마다 곱해짐) |
| 실험 기록·롤백 묶음 | Chaos Toolkit + 위 도구 | 하니스 | — |

## 검토 체크리스트(REQ-105)

- [x] 추천마다 근거 셀 키 또는 spike 절을 인용했다.
- [x] 응답 시간은 최소~최대로 적었다.
- [x] n=1 셀로 우열을 판단하지 않았다(S1·S3·S5·S7 은 "만들 수 있는가"만 썼다).
- [x] 데이터로 확인하지 않은 판단은 "추측"으로 표시했다.
