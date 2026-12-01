# 장애주입 도구 선택 가이드

> 근거는 [matrix.md](matrix.md)의 셀(키 `injector|wiring|domain|service|scenarioId`)과 [spike 기록](spike-2026-11-30.md)입니다.
> 대상은 spring-petclinic(Spring Boot 4.0, HikariCP, MySQL)과 비공개 서비스 3개입니다: community(Boot 2.7, MySQL), analytics(Boot 3.4, PostgreSQL), auth-user(MySQL + Redis). 자원 장애(R1·R2)는 petclinic 에만 걸었습니다. 여기 없는 앱에서 판정이 같다는 보장은 없습니다.
> 실행: petclinic `20261202-004001-bdca`(pumba-stress 를 `--inject-cgroup` 으로 바꾼 뒤 재실행), community `20261201-215924-6891`, analytics `20261201-220532-fb86`, auth-user `20261201-231415-b18b`. 모두 macOS arm64 Docker Desktop 한 호스트입니다.
> 반복하지 않은 셀(n=1)은 방향만 보여 줍니다. 도구 사이의 우열은 반복한 셀(S1b·S2·S4·S8·R1·R2, 3회)과 장애 의미가 같은 셀끼리만 비교했습니다.
> 데이터로 확인하지 않은 판단에는 "추측"이라고 적었습니다.

## 먼저 정할 것: 어떤 장애를 만들고 싶은가

도구를 고르기 전에 "장애를 어디에 거는가"를 정해야 합니다. 같은 "DB 지연 3000ms"라도 거는 단위가 다르면 다른 장애가 됩니다.

| 같은 설정(3000ms 지연) | 판정 요청 응답 시간 | 근거 셀 |
|---|---|---|
| Toxiproxy(프록시, TCP 스트림) | 39.1초(3회) | `toxiproxy|proxied|DB|petclinic|S2` |
| tc netem(DB netns, 패킷) | 40초 초과(3회). 이전 실행에서는 3회 중 1회가 39.1초로 통과(경계 흔들림) | `netem|direct|DB|petclinic|S2` |
| Pumba(netem) | 40초 초과(3회) | `pumba|direct|DB|petclinic|S2` |
| ChaosBlade network | 40초 초과(3회) | `chaosblade-net|direct|DB|petclinic|S2` |
| ChaosBlade JVM(`executeQuery` 호출마다) | 39.1~39.2초(3회) | `chaosblade-jvm|direct|DB|petclinic|S2` |
| CM4SB(Repository 호출마다) | 3.0초(3회) | `cm4sb|direct|DB|petclinic|S2` |

- 네트워크 계층 도구는 DB 로 오가는 패킷마다, ChaosBlade JVM 은 쿼리 실행마다 지연을 넣으므로 요청 한 번에 쿼리가 여러 번이면 지연이 곱해집니다. petclinic `/owners`는 쿼리를 약 13번 실행합니다(spike: `executeQuery` 3초 지연 → 39초).
- S2 판정 프로브는 40초입니다. 네트워크 계층 도구들의 응답이 이 경계(39~42초)에 걸려 **판정이 도구의 미세한 지연 방식에 따라 갈렸습니다**. 같은 앱 동작인데 Toxiproxy 는 PASS, Pumba·ChaosBlade network 는 RED 입니다. 경계 근처 판정은 도구 비교 근거로 쓰지 않습니다(⏱ 표식).
- **권장**: "DB 가 느릴 때 앱이 어떻게 되는가"를 사용자 관점 응답 시간으로 보려면 지연 크기를 판정 프로브보다 충분히 작게 잡고, 쿼리 횟수를 곱해 예상 응답 시간을 먼저 계산합니다. 300ms(S8)에서는 모든 도구의 응답이 15초 판정 프로브의 29% 이하(최대 4.35초)라 경계에 걸린 셀이 없었습니다(아래 표).

같은 비교를 300ms(S8)로 다시 했을 때입니다. 판정은 대상 3개 × 도구 전부 PASS(3회)이고, 응답 시간만 다릅니다.

| 대상 | CM4SB | ChaosBlade JVM | Toxiproxy | netem / Pumba / ChaosBlade network | 근거 셀 |
|---|---|---|---|---|---|
| petclinic | 316~322ms | 3998~4017ms | 3961~3985ms | 4286~4341ms | `cm4sb|direct|DB|petclinic|S8`, `chaosblade-jvm|direct|DB|petclinic|S8`, `toxiproxy|proxied|DB|petclinic|S8`, `netem|direct|DB|petclinic|S8` |
| community | 307~316ms | 316~325ms | 1821~2130ms | (실행 안 함) | `cm4sb|direct|DB|community|S8`, `chaosblade-jvm|direct|DB|community|S8`, `toxiproxy|proxied|DB|community|S8` |
| analytics | 613~675ms | 613~630ms | 918~1241ms | (실행 안 함) | `cm4sb|direct|DB|analytics|S8`, `chaosblade-jvm|direct|DB|analytics|S8`, `toxiproxy|proxied|DB|analytics|S8` |

- 지연이 붙는 곳은 설정에서 확인했습니다. CM4SB 는 Spring `@Repository` 메서드 호출마다(`watcher.repository=true`), ChaosBlade JVM 은 JDBC `executeQuery` 호출마다(petclinic·community 는 `ClientPreparedStatement`, analytics 는 `PgPreparedStatement`), Toxiproxy 는 DB 로 오가는 TCP 스트림에, 패킷 도구는 DB 컨테이너의 패킷에 지연을 넣습니다.
- 응답 시간을 300ms 로 나누면 요청 하나에 지연이 몇 번 붙었는지 보입니다. petclinic 은 CM4SB 1번, ChaosBlade JVM 약 13번, 네트워크 계층 약 13~14번입니다. community 는 CM4SB·ChaosBlade JVM 모두 1번, Toxiproxy 약 6번이고, analytics 는 CM4SB·ChaosBlade JVM 모두 2번, Toxiproxy 약 3~4번입니다.
- 그래서 같은 "300ms 지연"이 petclinic 에서는 도구에 따라 약 13배, community 에서는 약 6배 차이가 납니다. petclinic 에서 Repository 호출 1번이 쿼리 약 13번으로 이어지는 것은 응답 시간에서 추정한 것입니다(추측 — 대상 코드로 확인하지 않았습니다). Toxiproxy 가 `executeQuery`보다 많이 지연되는 것은 쿼리 외의 DB 왕복(트랜잭션 시작·커밋, 커넥션 확인 등)에도 지연이 붙기 때문으로 보입니다(추측).
- **권장**: 지연 장애의 크기는 도구가 지연을 거는 단위와 대상 앱의 호출 수를 함께 정해야 의미가 있습니다. "Repository 호출이 느려짐"을 보려면 CM4SB, "쿼리가 느려짐"은 ChaosBlade JVM, "DB 네트워크가 느려짐"은 네트워크 계층 도구를 씁니다.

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
- 네트워크 계층 도구도 고갈을 만들지만 응답 수가 시도마다 흔들렸습니다(2~10/15, ⚠ 표식). Toxiproxy 5~10/15, netem 2~6/15, ChaosBlade network 4~7/15. Pumba 는 이번 실행에서 3회 모두 6/15였지만 직전 실행(`20261201-212202-0b44`)에서는 5~7/15였습니다.
- **권장**: petclinic 에서 풀 고갈을 결정적으로 재현하려면 ChaosBlade JVM. 네트워크 계층 도구로 할 때는 반복 측정을 전제로 합니다.
- 이 결론은 petclinic 에만 해당합니다. community·analytics 에서는 같은 2초 지연(S4)으로 Toxiproxy·CM4SB·ChaosBlade JVM 모두 15/15 응답해(3회) 풀이 고갈되지 않았습니다. community 최대 응답은 Toxiproxy 26076~26090ms, ChaosBlade JVM 4016~4036ms, CM4SB 4013~4035ms 였습니다(`toxiproxy|proxied|DB|community|S4`, `chaosblade-jvm|direct|DB|community|S4`, `cm4sb|direct|DB|community|S4`, `chaosblade-jvm|direct|DB|analytics|S4`). 풀 고갈 재현 여부는 도구보다 대상 앱의 요청당 쿼리 수와 풀 크기에 달려 있습니다.

### 5. 장애가 끝난 뒤 복구를 검증하고 싶다

- 복구 시나리오(S5)는 연결 거부 장애를 쓰므로 Toxiproxy·netem 만 측정됐습니다(둘 다 30초 안에 복귀). 다른 도구의 원복 동작은 매 시나리오의 원복 확인(표 3 "원복 확인 실패")과 서비스 self-test 로 확인했습니다.
- 원복 책임이 도구 프로세스에 묶인 도구(Pumba: `--duration` 만료 또는 SIGTERM 때 원복)는 그 프로세스가 비정상 종료하면 장애가 남을 수 있습니다(추측 — SIGKILL 경로는 실험하지 않았습니다). 하니스는 스택 종료 시 보조 컨테이너를 정리하지만 tc qdisc 자체를 되돌리지는 않습니다.

### 6. 실험을 선언적으로 정의하고 결과를 남기고 싶다

- **Chaos Toolkit** 은 장애를 직접 만들지 않고, 정상 상태 가설·장애 주입·롤백을 JSON 실험으로 묶어 실행합니다. 이번 비교에서는 CM4SB·Toxiproxy 를 HTTP 로만 호출했습니다(표 4).
- 실험 3개 결과(표 4): 3초 지연은 `completed`(가설 통과), 예외는 `deviated`, 프록시 비활성은 `failed`(가설 프로브 타임아웃을 CTK 는 실패로 기록). 하니스 판정과 같은 축이 아닙니다.
- 가설이 "응답 200" 하나라서 "느리지만 성공"과 "빠른 실패"를 구분하지 못합니다. 하니스처럼 최소/이상 기준을 나눠야 하면 가설 프로브를 여러 개 쓰거나 하니스 판정을 그대로 씁니다.
- 롤백은 기본으로 가설이 깨질 때만 실행되므로 `--rollback-strategy always`를 줍니다.
- 결과는 저널의 `status`가 아니라 `deviated` 필드로 판단합니다(가설이 깨져도 `status`는 `completed`). 장애를 건 뒤 몇 초 기다리고 가설을 확인합니다 — Toxiproxy 프록시를 끈 직후에는 열린 풀 커넥션이 요청 1건을 더 처리했습니다([usage-notes](usage-notes.md) Toxiproxy·Chaos Toolkit 절).

### 7. 같은 장애 종류라도 의존성(DB, Redis)마다 도구 판정이 다르다

auth-user(MySQL + Redis)에서 같은 도구 4종을 두 의존성에 걸었을 때입니다(run `20261201-231415-b18b`).

| 시나리오 | DB | Redis |
|---|---|---|
| S1 연결 거부 | Toxiproxy PASS(503, 7ms), netem RED(15초 무응답) | Toxiproxy RED(15초 무응답), netem PASS(503, 12ms) |
| S3 리셋 | Toxiproxy PASS(503, 4ms), netem RED(15초 무응답) | Toxiproxy RED(15초 무응답), netem PASS(503, 10ms) |
| S1b 블랙홀 | 4종 모두 RED(3회) | 4종 모두 RED(3회) |
| S2 지연 3초 | Toxiproxy 3017~3025ms, 패킷 도구 3종 6012~6033ms | 4종 모두 3006~3027ms |

- 근거: `toxiproxy|proxied|DB|auth-user|S1`, `netem|direct|DB|auth-user|S1`, `toxiproxy|proxied|REDIS|auth-user|S1`, `netem|direct|REDIS|auth-user|S1`, `toxiproxy|proxied|DB|auth-user|S2`, `pumba|direct|DB|auth-user|S2`, `netem|direct|DB|auth-user|S1b`, `netem|direct|REDIS|auth-user|S1b`.
- 연결 거부·리셋에서 Toxiproxy 와 netem 의 판정이 DB 와 Redis 에서 정반대로 나왔습니다. 두 도구는 거부를 만드는 방식이 다릅니다(Toxiproxy 는 프록시를 끔, netem 은 의존성 포트에 TCP reset 응답). 어느 방식에서 앱의 어느 클라이언트(JDBC 드라이버, Redis 클라이언트)가 빨리 실패하는지가 갈린 것으로 보입니다. 원인은 확인하지 않았습니다(추측). n=1 셀입니다.
- DB 지연에서 Toxiproxy 는 3.0초, 패킷 도구는 6.0초로 지연이 붙은 횟수가 달랐습니다. Redis 에서는 네 도구가 같았습니다.
- **권장**: 한 의존성에서 얻은 도구의 판정을 다른 의존성에 그대로 옮기지 않습니다. 연결 거부·리셋 대응을 확인할 때는 거부 방식이 다른 도구 두 개(Toxiproxy 와 netem)로 의존성마다 확인합니다.

### 8. 서비스 CPU 가 포화될 때를 재현하고 싶다

petclinic 서비스 컨테이너에 CPU 1개 제한을 걸고, 워커 4개로 100% 부하를 걸었습니다(R1, 3회).

| 도구 | 관측 CPU | 판정 요청 응답 | 근거 셀 |
|---|---|---|---|
| 쉘 stress(기준) | 100~103% | 19~193ms | `shell-stress|n/a|SERVICE|petclinic|R1` |
| stress-ng | 99~100% | 98~124ms | `stress-ng|n/a|SERVICE|petclinic|R1` |
| Pumba stress | 98~103% | 113~189ms | `pumba-stress|n/a|SERVICE|petclinic|R1` |
| ChaosBlade cpu | 99~100% | 113~164ms | `chaosblade-res|n/a|SERVICE|petclinic|R1` |

- 네 도구 모두 CPU 를 포화시켰고 판정은 모두 PASS(응답 1초 미만)입니다. 응답 시간 차이(최대 193ms 안쪽)로 도구의 우열을 가리지 않습니다. 시도 하나가 무부하 수준(19~22ms)으로 나오는 일이 직전 실행에서는 ChaosBlade, 이번 실행에서는 쉘 stress 에 있었습니다. 원인은 확인하지 않았습니다. CPU 가 100%를 넘는 값은 `docker stats` 표본 오차로 보입니다(추측).
- 고르는 기준은 운영 특성입니다.
  - 대상 이미지에 쉘(`sh`, `setsid`)이 있고 추가 설치를 원하지 않으면 **쉘 stress**. 시간 제한이 없으므로 원복을 하니스나 사람이 확실히 해야 합니다.
  - 원복이 실패해도 부하가 스스로 끝나야 하면 **stress-ng**(`--timeout`) 또는 **Pumba stress**(`--duration`).
  - 대상 컨테이너 안에 아무것도 복사할 수 없으면 **Pumba stress**. 대신 docker.sock(호스트 root 수준 권한)이 필요합니다.
  - ChaosBlade 는 원복이 약 4.3초로 다른 도구(0.1~0.5초)보다 길었습니다.
- 제한은 JVM 기동 뒤에 겁니다. 처음부터 1코어로 띄운 서비스와 결과가 다를 수 있습니다([usage-notes](usage-notes.md) "자원 장애 공통 사항").

### 9. 서비스 메모리가 부족할 때를 재현하고 싶다

petclinic 서비스 컨테이너에 1024MiB 제한을 걸고, 여유의 60%(약 320MiB)를 점유했습니다(R2, 3회).

| 도구 | 관측 메모리 | 판정 요청 응답 | 근거 셀 |
|---|---|---|---|
| 쉘 stress(기준) | 830/1024MB | 17~20ms | `shell-stress|n/a|SERVICE|petclinic|R2` |
| stress-ng | 820~821/1024MB | 19~25ms | `stress-ng|n/a|SERVICE|petclinic|R2` |
| Pumba stress | 816~817/1024MB | 18~26ms | `pumba-stress|n/a|SERVICE|petclinic|R2` |
| ChaosBlade mem | 지원하지 않음(N/S) | — | `chaosblade-res|n/a|SERVICE|petclinic|R2` |

- 바이트 단위로 점유량을 정할 수 있는 세 도구는 모두 목표만큼 점유했고, 서비스는 죽지 않고 PASS 였습니다.
- **ChaosBlade `mem load`는 컨테이너 메모리 압박에 쓰지 않습니다.** `--mem-percent`가 컨테이너 한도가 아니라 호스트 전체 사용률(MemTotal 기준)을 목표로 해, 같은 값에서도 호스트의 다른 사용량에 따라 0MiB 또는 목표의 2배를 점유했습니다([decisions.md](decisions.md) "3단계 확인 기록: ChaosBlade mem-percent").
- **권장**: 원복 실패에도 스스로 끝나는 **stress-ng**(`--vm-bytes`, `--timeout`). 대상 컨테이너에 복사할 수 없으면 **Pumba stress**.
- 이번 점유량은 서비스를 죽이지 않는 수준입니다. 한도에 더 가까운 압박(서비스 사망)은 재지 않았습니다.

### 10. 다른 Spring Boot 버전에서 앱 내부 도구를 쓰고 싶다

community(Boot 2.7, CM4SB 2.7.2)와 analytics(Boot 3.4, CM4SB 3.2.2)에 앱 내부 도구 두 종을 변형 이미지로 넣어 S0·S2·S4·S7·S8 을 돌렸습니다. 앱 소스는 바꾸지 않았습니다.

- 대상마다 두 도구의 셀 10개(시나리오 5개 × 도구 2개)가 모두 PASS 였습니다(S0 은 1회, 나머지는 3회). 무장애 응답(S0)은 5~8ms 로 기본 이미지 위의 Toxiproxy(5~7ms)와 차이가 없었습니다(`cm4sb|direct|DB|community|S0`, `chaosblade-jvm|direct|DB|analytics|S0`).
- 호출 예외(S7)는 두 도구 모두 즉시 500 이었습니다: community CM4SB 8~22ms, ChaosBlade JVM 14~45ms, analytics CM4SB 3~10ms, ChaosBlade JVM 6~23ms(`cm4sb|direct|DB|community|S7`, `chaosblade-jvm|direct|DB|community|S7`, `cm4sb|direct|DB|analytics|S7`, `chaosblade-jvm|direct|DB|analytics|S7`).
- 두 대상에서는 두 도구의 지연 결과(S2·S8)가 거의 같았습니다. 응답 시간으로 보면 판정 요청 하나의 Repository 호출 수와 `executeQuery` 호출 수가 같습니다(community 1번, analytics 2번). petclinic 에서는 약 13배 차이가 났습니다(위 "먼저 정할 것").
- ChaosBlade JVM 은 PostgreSQL 대상에서 JDBC 클래스를 `PgPreparedStatement`로 바꿔야 합니다. 어댑터는 설정의 DB 종류(`mysql`/`postgres`)로 고릅니다.
- **권장**: Spring Boot 2.7·3.4·4.0 모두 CM4SB 를 그 버전에 맞는 jar(2.7.2 / 3.2.2 / 4.0.0)로 쓸 수 있었습니다. 앱 설정을 못 바꾸거나 Spring 이 아니면 ChaosBlade JVM 을 쓰되, JDK 런타임 이미지와 DB 드라이버 클래스 이름이 필요합니다.

## 요약 표

| 목적 | 1순위 | 대안 | 피할 것 |
|---|---|---|---|
| 연결 거부·리셋 구분 | Toxiproxy | netem(구분 불가) | Pumba, ChaosBlade network(거부 없음) |
| 운영과 같은 직결 경로 유지 | netem | ChaosBlade network | Toxiproxy(배선 변경 필요) |
| 블랙홀 | 아무 네트워크 계층 도구 | docker pause | 앱 내부 도구(불가) |
| 의존성 예외 | CM4SB(Spring) | ChaosBlade JVM | 네트워크 계층 도구(불가) |
| 커넥션 풀 고갈 | ChaosBlade JVM | 네트워크 계층 + 반복 측정 | CM4SB(재현 안 됨) |
| 사용자 체감 지연(쿼리 횟수 무관) | CM4SB | — | 네트워크 계층(쿼리마다 곱해짐) |
| 쿼리 단위 지연 | ChaosBlade JVM | 네트워크 계층(쿼리 밖 왕복도 지연) | CM4SB(Repository 호출 단위) |
| 의존성별 거부·리셋 대응 | Toxiproxy + netem 둘 다 | — | 한 도구 결과를 다른 의존성에 일반화 |
| 서비스 CPU 포화 | stress-ng | 쉘 stress, Pumba stress, ChaosBlade cpu | — |
| 서비스 메모리 압박 | stress-ng | Pumba stress, 쉘 stress | ChaosBlade mem(호스트 기준 %) |
| 실험 기록·롤백 묶음 | Chaos Toolkit + 위 도구 | 하니스 | — |

## 검토 체크리스트

- [x] 추천마다 근거 셀 키 또는 spike 절을 인용했다.
- [x] 응답 시간은 최소~최대로 적었다.
- [x] n=1 셀로 우열을 판단하지 않았다(S1·S3·S5·S7 은 "만들 수 있는가"와 의존성별 차이만 썼다).
- [x] 데이터로 확인하지 않은 판단은 "추측"으로 표시했다.
