# 장애주입 도구 비교 매트릭스

> 생성물이다 — 직접 고치지 않는다. 다시 만들기: `./gradlew renderComparison -Pchaos.config=config/compare-petclinic.yaml`.
> 입력: `docs/reports/compare-cells.json`, `docs/reports/compare-journals/`, `config/compare-*.yaml`, `docs/reports/ctk-results.json`.
> 해석과 선택 기준은 [selection-guide.md](selection-guide.md), 도구별 사용 특이 사항은 [usage-notes.md](usage-notes.md).

## 표 1. 주입기 개요

| 주입기 | 설정 | 도구 | 버전 | 주입 지점 | 주입 단위 | 확인 방식 | 지원 FaultKind |
|---|---|---|---|---|---|---|---|
| toxiproxy | compare-analytics.yaml | Toxiproxy | 2.11.0 | NETWORK_PROXY | TCP 스트림(프록시) | independent | BANDWIDTH, DOWN_BLACKHOLE, DOWN_REFUSE, LATENCY, RESET, TIMEOUT |
| toxiproxy | compare-authuser-local.yaml | Toxiproxy | 2.11.0 | NETWORK_PROXY | TCP 스트림(프록시) | independent | BANDWIDTH, DOWN_BLACKHOLE, DOWN_REFUSE, LATENCY, RESET, TIMEOUT |
| toxiproxy | compare-community.yaml | Toxiproxy | 2.11.0 | NETWORK_PROXY | TCP 스트림(프록시) | independent | BANDWIDTH, DOWN_BLACKHOLE, DOWN_REFUSE, LATENCY, RESET, TIMEOUT |
| toxiproxy | compare-petclinic.yaml | Toxiproxy | 2.11.0 | NETWORK_PROXY | TCP 스트림(프록시) | independent | BANDWIDTH, DOWN_BLACKHOLE, DOWN_REFUSE, LATENCY, RESET, TIMEOUT |
| netem | compare-authuser-local.yaml | tc/iptables (netshoot) | netshoot v0.13 | CONTAINER_NETNS | 패킷 — 지연은 의존성 인터페이스 전체 egress, 거부·차단은 의존성 포트 수신(iptables). REFUSE 와 RESET 은 같은 규칙 | independent | DOWN_BLACKHOLE, DOWN_REFUSE, LATENCY, RESET |
| netem | compare-petclinic.yaml | tc/iptables (netshoot) | netshoot v0.13 | CONTAINER_NETNS | 패킷 — 지연은 의존성 인터페이스 전체 egress, 거부·차단은 의존성 포트 수신(iptables). REFUSE 와 RESET 은 같은 규칙 | independent | DOWN_BLACKHOLE, DOWN_REFUSE, LATENCY, RESET |
| pumba | compare-authuser-local.yaml | Pumba | 1.6.0 | CONTAINER_NETNS | 패킷(netem) — 의존성 인터페이스 전체 egress, 블랙홀은 loss 100% | independent | DOWN_BLACKHOLE, LATENCY |
| pumba | compare-petclinic.yaml | Pumba | 1.6.0 | CONTAINER_NETNS | 패킷(netem) — 의존성 인터페이스 전체 egress, 블랙홀은 loss 100% | independent | DOWN_BLACKHOLE, LATENCY |
| chaosblade-net | compare-authuser-local.yaml | ChaosBlade network | 1.8.2 | CONTAINER_NETNS | 패킷 — 지연은 의존성 포트 출발(--local-port), 차단은 의존성 포트 도착(drop) | independent | DOWN_BLACKHOLE, LATENCY |
| chaosblade-net | compare-petclinic.yaml | ChaosBlade network | 1.8.2 | CONTAINER_NETNS | 패킷 — 지연은 의존성 포트 출발(--local-port), 차단은 의존성 포트 도착(drop) | independent | DOWN_BLACKHOLE, LATENCY |
| chaosblade-jvm | compare-analytics.yaml | ChaosBlade JVM | 1.8.2 | IN_PROCESS | JDBC 메서드 호출(PgPreparedStatement.executeQuery); CALL_ERROR=SQLTransientConnectionException | self-reported | CALL_ERROR, LATENCY |
| chaosblade-jvm | compare-community.yaml | ChaosBlade JVM | 1.8.2 | IN_PROCESS | JDBC 메서드 호출(ClientPreparedStatement.executeQuery); CALL_ERROR=SQLTransientConnectionException | self-reported | CALL_ERROR, LATENCY |
| chaosblade-jvm | compare-petclinic.yaml | ChaosBlade JVM | 1.8.2 | IN_PROCESS | JDBC 메서드 호출(ClientPreparedStatement.executeQuery); CALL_ERROR=SQLTransientConnectionException | self-reported | CALL_ERROR, LATENCY |
| cm4sb | compare-analytics.yaml | Chaos Monkey for Spring Boot | 3.2.2 | IN_PROCESS | Spring @Repository 메서드 호출; CALL_ERROR=DataAccessResourceFailureException | self-reported | CALL_ERROR, LATENCY |
| cm4sb | compare-community.yaml | Chaos Monkey for Spring Boot | 2.7.2 | IN_PROCESS | Spring @Repository 메서드 호출; CALL_ERROR=DataAccessResourceFailureException | self-reported | CALL_ERROR, LATENCY |
| cm4sb | compare-petclinic.yaml | Chaos Monkey for Spring Boot | 4.0.0 | IN_PROCESS | Spring @Repository 메서드 호출; CALL_ERROR=DataAccessResourceFailureException | self-reported | CALL_ERROR, LATENCY |
| docker-pause | compare-petclinic.yaml | docker CLI(pause) | Docker Engine | CONTAINER_RUNTIME | 컨테이너 전체 정지(docker pause) | independent | DOWN_BLACKHOLE |
| chaosblade-res | compare-petclinic.yaml | ChaosBlade cpu/mem | 1.8.2 | CONTAINER_RUNTIME | 서비스 컨테이너 안 ChaosBlade 실험(cpu fullload / mem load --mode ram, 퍼센트) | independent | CPU_SATURATE, MEM_PRESSURE |
| pumba-stress | compare-petclinic.yaml | Pumba stress | 1.6.0 | CONTAINER_RUNTIME | 서비스 컨테이너 cgroup 을 부모로 하는 stress-ng 보조 컨테이너 | independent | CPU_SATURATE, MEM_PRESSURE |
| shell-stress | compare-petclinic.yaml | sh (docker exec) | Docker Engine | CONTAINER_RUNTIME | 서비스 컨테이너 안 쉘 프로세스(CPU 루프 / head\|tail 메모리 점유) | independent | CPU_SATURATE, MEM_PRESSURE |
| stress-ng | compare-petclinic.yaml | stress-ng | alexeiled/stress-ng (tools.lock 다이제스트) | CONTAINER_RUNTIME | 서비스 컨테이너 안 stress-ng 프로세스(정적 바이너리 복사) | independent | CPU_SATURATE, MEM_PRESSURE |

## 표 2. 실측 매트릭스

값: `verdict [일치 시도/전체] · 상태 · 응답 시간`(S4 는 응답 수·최대 시간, S5 는 복귀 여부). 표식: ⚠ 흔들림(시도마다 결과·상태가 다름), ⏱ 경계(응답 시간이 판정 프로브 타임아웃의 90% 이상), ⓢ 자기 보고(주입 확인을 도구 응답으로만 함), † 같은 규칙(netem 의 S1·S3 는 같은 iptables 규칙).

| 도메인 | 대상 | 시나리오 | toxiproxy (proxied) | netem (direct) | pumba (direct) | chaosblade-net (direct) | chaosblade-jvm (direct) | cm4sb (direct) | docker-pause (proxied) |
|---|---|---|---|---|---|---|---|---|---|
| DB | auth-user | S1 down | PASS [1/1] · 503 · 9ms | RED [1/1] · TIMEOUT · 15000ms † | NS | NS | — | — | — |
| DB | auth-user | S1b down-blackhole | RED [3/3] · TIMEOUT · 15000ms | RED [3/3] · TIMEOUT · 15000ms | RED [3/3] · TIMEOUT · 15000ms | RED [3/3] · TIMEOUT · 15000ms | — | — | — |
| DB | auth-user | S2 latency+3s | PASS [3/3] · 200 · 3011~3015ms | PASS [3/3] · 200 · 6008~6019ms | PASS [3/3] · 200 · 6012~6014ms | PASS [3/3] · 200 · 6006~6007ms | — | — | — |
| DB | auth-user | S3 reset | PASS [1/1] · 503 · 5ms | RED [1/1] · TIMEOUT · 15000ms † | NS | NS | — | — | — |
| DB | auth-user | S5 recover | PASS [1/1] · 복귀 | PASS [1/1] · 복귀 | NS | NS | — | — | — |
| DB | petclinic | S0 no-fault | PASS [1/1] · 200 · 27ms | PASS [1/1] · 200 · 26ms | PASS [1/1] · 200 · 30ms | PASS [1/1] · 200 · 24ms | PASS [1/1] · 200 · 23ms ⓢ | PASS [1/1] · 200 · 24ms ⓢ | PASS [1/1] · 200 · 25ms |
| DB | petclinic | S1 down | RED [1/1] · TIMEOUT · 15000ms | RED [1/1] · TIMEOUT · 15000ms † | NS | NS | NS | NS | NS |
| DB | petclinic | S1b down-blackhole | RED [3/3] · TIMEOUT · 15000ms | RED [3/3] · TIMEOUT · 15000ms | RED [3/3] · TIMEOUT · 15000ms | RED [3/3] · TIMEOUT · 15000ms | NS | NS | RED [3/3] · TIMEOUT · 15000ms |
| DB | petclinic | S2 latency+3s | PASS [3/3] · 200 · 39128~39187ms ⏱ | RED [3/3] · TIMEOUT · 40000ms | RED [3/3] · TIMEOUT · 40000ms | RED [3/3] · TIMEOUT · 40000ms | PASS [3/3] · 200 · 39172~39244ms ⏱ ⓢ | PASS [3/3] · 200 · 3027~3035ms ⓢ | NS |
| DB | petclinic | S3 reset | RED [1/1] · TIMEOUT · 15000ms | RED [1/1] · TIMEOUT · 15000ms † | NS | NS | NS | NS | NS |
| DB | petclinic | S4 pool-exhaust | RED [3/3] · 응답 10/15,8/15,6/15 · 최대 30000ms ⚠ ⏱ | RED [3/3] · 응답 6/15,2/15,4/15 · 최대 30000ms ⚠ ⏱ | RED [3/3] · 응답 6/15,5/15,7/15 · 최대 30000ms ⚠ ⏱ | RED [3/3] · 응답 6/15,2/15,5/15 · 최대 30000ms ⚠ ⏱ | RED [3/3] · 응답 10/15 · 최대 30000ms ⏱ ⓢ | PASS [3/3] · 응답 15/15 · 최대 2068~2084ms ⓢ | NS |
| DB | petclinic | S5 recover | PASS [1/1] · 복귀 | PASS [1/1] · 복귀 | NS | NS | NS | NS | NS |
| DB | petclinic | S7 call-error | NS | NS | NS | NS | PASS [1/1] · 500 · 59ms ⓢ | PASS [1/1] · 500 · 15ms ⓢ | NS |
| REDIS | auth-user | S1 down | RED [1/1] · TIMEOUT · 15000ms | PASS [1/1] · 503 · 20ms † | NS | NS | — | — | — |
| REDIS | auth-user | S1b down-blackhole | RED [3/3] · TIMEOUT · 15000ms | RED [3/3] · TIMEOUT · 15000ms | RED [3/3] · TIMEOUT · 15000ms | RED [3/3] · TIMEOUT · 15000ms | — | — | — |
| REDIS | auth-user | S2 latency+3s | PASS [3/3] · 200 · 3006~3010ms | PASS [3/3] · 200 · 3014~3017ms | PASS [3/3] · 200 · 3012~3023ms | PASS [3/3] · 200 · 3009~3019ms | — | — | — |
| REDIS | auth-user | S3 reset | RED [1/1] · TIMEOUT · 15000ms | PASS [1/1] · 503 · 10ms † | NS | NS | — | — | — |
| REDIS | auth-user | S5 recover | PASS [1/1] · 복귀 | PASS [1/1] · 복귀 | NS | NS | — | — | — |

## 표 3. 주입 운영 지표

단위 ms, `최소 / 중앙값 / 최대`. command 주입기 수치에는 어댑터 오버헤드(일회성 `docker run` 등)가 포함된다 — 도구 자체의 반응 속도로 읽지 않는다. 준비는 prepare 훅(attach, 사이드카 생성).

| 주입기 | 준비 | 주입 | 원복 | 주입 확인(ACTIVE/UNVERIFIED/INACTIVE) | 원복 확인 실패 | 주입 행 수 |
|---|---|---|---|---|---|---|
| toxiproxy | — | 0 / 1 / 4 | 1 / 7 / 7414 | 30/0/0 | 0 | 30 |
| netem | — | 218 / 236 / 314 | 229 / 249 / 5137 | 30/0/0 | 0 | 30 |
| pumba | — | 2098 / 2269 / 5359 | 1684 / 1737 / 2778 | 21/0/0 | 0 | 21 |
| chaosblade-net | 799 / 848 / 1048 | 909 / 935 / 1001 | 863 / 883 / 1054 | 21/0/0 | 0 | 21 |
| chaosblade-jvm | 6326 / 6326 / 6326 | 832 / 868 / 1144 | 865 / 878 / 964 | 7/0/0 | 0 | 7 |
| cm4sb | — | 1057 / 1086 / 1153 | 443 / 448 / 473 | 7/0/0 | 0 | 7 |
| docker-pause | — | 43 / 47 / 60 | 46 / 49 / 74 | 3/0/0 | 0 | 3 |

## 표 4. Chaos Toolkit 대조

CTK 실행: `20261201-085553-4f95`

| 실험 | CTK 상태 | 소요(ms) | 롤백 | 실험 후 잔존 | 대조 하니스 셀 | 하니스 verdict |
|---|---|---|---|---|---|---|
| s1-toxiproxy-down | failed | 19494 | 실행 | clean | `toxiproxy|proxied|DB|petclinic|S1` | RED |
| s2-cm4sb-latency | completed | 4484 | 실행 | clean | `cm4sb|direct|DB|petclinic|S2` | PASS |
| s7-cm4sb-error | deviated | 1156 | 실행 | clean | `cm4sb|direct|DB|petclinic|S7` | PASS |

해석 규칙(고정 문구):

- CTK 의 가설은 "판정 요청이 200" 하나다. `deviated` 는 장애가 사용자 응답에 보였다는 뜻이고, 하니스의 최소/이상 기준(유한 시간 응답 / 503 명시적 degrade)과 표현력이 다르다. 두 판정은 같은 축이 아니다.
- `s1-toxiproxy-down` 은 `-cm4sb` 변형 이미지 위에서 돌고, 대조 셀은 기본 이미지다. 두 이미지의 무장애 응답 차이는 표 2의 S0 행으로 함께 본다.
- CTK 는 HTTP 프로바이더만 쓴다(docker.sock 없음). 장애 자체는 CM4SB·Toxiproxy 가 만든다.
