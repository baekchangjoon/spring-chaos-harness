# 복원력 격차 리포트 (resilience gap report)

> 자동 생성 — 원본은 `docs/reports/gap-cells.json`. 이 파일을 직접 고치지 않는다.
> `red` = 장애에 대한 서비스 대응 미비(발견), `pass` = 최소 합격 신호 충족, `N/S` = 주입기 미지원, `N/A` = 대상에 비적용, `INVALID` = 하니스 측 문제로 판정 불가.
> 최소 합격 = 유한 시간 내 응답(무한 hang 없음) + 복구 후 정상 복귀. 이상 = 503/degraded 등 명시적 대응.

- 마지막 실행: `20261201-221101-89da` · 설정 `chaos-harness.yaml` · 하니스 `e0a2cfd`

| 주입기 | 배선 | 도메인 | 서비스 | 시나리오 | verdict | 최소신호 | 이상신호 | 근거 | 실행 |
|---|---|---|---|---|---|---|---|---|---|
| toxiproxy | proxied | DB | analytics | S1 down | pass | ✅ | — | status=500 (23ms, 179B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | analytics | S2 latency+3s | pass | ✅ | — | status=200 (9015ms, 36B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | analytics | S3 reset | pass | ✅ | — | status=500 (13ms, 179B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | analytics | S4 pool-exhaust | red | ❌ | — | 동시 15req, 응답 13/15, 최대 30000ms | 20261201-221101-89da |
| toxiproxy | proxied | DB | analytics | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | 20261201-221101-89da |
| jdbc-side | direct | DB | analytics | S6 table-lock | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | auth-user | S1 down | pass | ✅ | ✅ | status=503 (8ms, 17B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | auth-user | S2 latency+3s | pass | ✅ | — | status=200 (3014ms, 15B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | auth-user | S3 reset | pass | ✅ | — | status=503 (5ms, 17B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | auth-user | S4 pool-exhaust | pass | ✅ | — | 동시 15req, 응답 15/15, 최대 20055ms | 20261201-221101-89da |
| toxiproxy | proxied | DB | auth-user | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | 20261201-221101-89da |
| jdbc-side | direct | DB | auth-user | S6 table-lock | N/A | — | — | N/A: lockTable 없음(특정 테이블을 조회하지 않는 엔드포인트) | 20261201-221101-89da |
| toxiproxy | proxied | DB | community | S1 down | pass | ✅ | — | status=500 (25ms, 115B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | community | S2 latency+3s | pass | ✅ | — | status=200 (18032ms, 2B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | community | S3 reset | pass | ✅ | — | status=500 (8ms, 115B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | community | S4 pool-exhaust | pass | ✅ | — | 동시 15req, 응답 15/15, 최대 24080ms | 20261201-221101-89da |
| toxiproxy | proxied | DB | community | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | 20261201-221101-89da |
| jdbc-side | direct | DB | community | S6 table-lock | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | diary | S1 down | pass | ✅ | ✅ | status=503 (9ms, 17B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | diary | S2 latency+3s | pass | ✅ | — | status=200 (3017ms, 15B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | diary | S3 reset | pass | ✅ | — | status=503 (5ms, 17B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | diary | S4 pool-exhaust | pass | ✅ | ✅ | 동시 15req, 응답 15/15, 최대 14062ms | 20261201-221101-89da |
| toxiproxy | proxied | DB | diary | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | 20261201-221101-89da |
| jdbc-side | direct | DB | diary | S6 table-lock | N/A | — | — | N/A: lockTable 없음(특정 테이블을 조회하지 않는 엔드포인트) | 20261201-221101-89da |
| toxiproxy | proxied | DB | mindgraph | S1 down | pass | ✅ | ✅ | status=503 (12ms, 17B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | mindgraph | S2 latency+3s | pass | ✅ | — | status=200 (3012ms, 15B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | mindgraph | S3 reset | pass | ✅ | — | status=503 (7ms, 17B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | mindgraph | S4 pool-exhaust | pass | ✅ | ✅ | 동시 15req, 응답 15/15, 최대 10030ms | 20261201-221101-89da |
| toxiproxy | proxied | DB | mindgraph | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | 20261201-221101-89da |
| jdbc-side | direct | DB | mindgraph | S6 table-lock | N/A | — | — | N/A: lockTable 없음(특정 테이블을 조회하지 않는 엔드포인트) | 20261201-221101-89da |
| docker-pause | proxied | DB | petclinic | S1 down | N/S | — | — | N/S: docker-pause 은(는) DOWN_REFUSE 미지원 | 20261201-221101-89da |
| toxiproxy | proxied | DB | petclinic | S1 down | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | 20261201-221101-89da |
| docker-pause | proxied | DB | petclinic | S1b down-blackhole | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | 20261201-221101-89da |
| docker-pause | direct | DB | petclinic | S1b down-blackhole | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | petclinic | S1b down-blackhole | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | 20261201-221101-89da |
| docker-pause | proxied | DB | petclinic | S2 latency+3s | N/S | — | — | N/S: docker-pause 은(는) LATENCY 미지원 | 20261201-221101-89da |
| toxiproxy | proxied | DB | petclinic | S2 latency+3s | pass | ✅ | — | status=200 (39114ms, 4616B), baseline=200 | 20261201-221101-89da |
| docker-pause | proxied | DB | petclinic | S3 reset | N/S | — | — | N/S: docker-pause 은(는) RESET 미지원 | 20261201-221101-89da |
| toxiproxy | proxied | DB | petclinic | S3 reset | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | DB | petclinic | S4 pool-exhaust | red | ❌ | — | 동시 15req, 응답 0/15, 최대 30000ms | 20261201-221101-89da |
| docker-pause | proxied | DB | petclinic | S5 recover | N/S | — | — | N/S: docker-pause 은(는) DOWN_REFUSE 미지원 | 20261201-221101-89da |
| toxiproxy | proxied | DB | petclinic | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | 20261201-221101-89da |
| jdbc-side | direct | DB | petclinic | S6 table-lock | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | analytics | S1 down | pass | ✅ | — | status=200 (5ms, 36B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | analytics | S2 latency+3s | pass | ✅ | — | status=200 (4ms, 36B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | analytics | S3 reset | pass | ✅ | ✅ | status=200 (4ms, 36B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | analytics | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | analytics | K1 consume-chain | pass | ✅ | ✅ | 발행 1건이 60s 내 집계 반영(totalPoints 0→1) | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | analytics | K2 catch-up-after-outage | pass | ✅ | ✅ | 장애 중 발행분을 복구 후 90s 내 따라잡음 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | community | S1 down | pass | ✅ | — | status=200 (6ms, 2B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | community | S2 latency+3s | pass | ✅ | — | status=200 (5ms, 2B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | community | S3 reset | pass | ✅ | ✅ | status=200 (5ms, 2B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | community | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | diary | S1 down | pass | ✅ | — | status=200 (3ms, 15B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | diary | S2 latency+3s | pass | ✅ | — | status=200 (3ms, 15B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | diary | S3 reset | pass | ✅ | ✅ | status=200 (3ms, 15B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | diary | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | mindgraph | S1 down | pass | ✅ | — | status=200 (6ms, 15B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | mindgraph | S2 latency+3s | pass | ✅ | — | status=200 (5ms, 15B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | mindgraph | S3 reset | pass | ✅ | ✅ | status=200 (5ms, 15B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | KAFKA | mindgraph | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | 20261201-221101-89da |
| toxiproxy | proxied | REDIS | auth-user | S1 down | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | REDIS | auth-user | S2 latency+3s | pass | ✅ | — | status=200 (3012ms, 15B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | REDIS | auth-user | S3 reset | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | REDIS | auth-user | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | 20261201-221101-89da |
| toxiproxy | proxied | REDIS | mindgraph | S1 down | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | REDIS | mindgraph | S2 latency+3s | pass | ✅ | — | status=200 (3016ms, 15B), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | REDIS | mindgraph | S3 reset | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | 20261201-221101-89da |
| toxiproxy | proxied | REDIS | mindgraph | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | 20261201-221101-89da |
| docker-api | n/a | INSTANCE | auth-user | I1 freeze | pass | ✅ | ✅ | 프리즈 중 무응답, 해제 후 60s 내 복귀 | 20261201-221101-89da |
| docker-api | n/a | INSTANCE | auth-user | I2 kill+restart | pass | ✅ | ✅ | 재기동 후 4493ms 만에 복귀 | 20261201-221101-89da |
| docker-api | n/a | INSTANCE | auth-user | I3 cpu-throttle 5% | pass | ✅ | ✅ | 5%코어에서 status=200 (538ms), 해제 후 복귀 | 20261201-221101-89da |
| docker-api | n/a | INSTANCE | auth-user | I4 memory-pressure 96MB | pass | ✅ | — | OOM-kill 발생, 이후 정상 복귀 | 20261201-221101-89da |
| docker-api | n/a | INSTANCE | diary | I1 freeze | pass | ✅ | ✅ | 프리즈 중 무응답, 해제 후 60s 내 복귀 | 20261201-221101-89da |
| docker-api | n/a | INSTANCE | diary | I2 kill+restart | pass | ✅ | ✅ | 재기동 후 4345ms 만에 복귀 | 20261201-221101-89da |
| docker-api | n/a | INSTANCE | diary | I3 cpu-throttle 5% | pass | ✅ | ✅ | 5%코어에서 status=200 (52ms), 해제 후 복귀 | 20261201-221101-89da |
| docker-api | n/a | INSTANCE | diary | I4 memory-pressure 96MB | pass | ✅ | — | OOM-kill 발생, 이후 정상 복귀 | 20261201-221101-89da |
| docker-api | n/a | INSTANCE | petclinic | I1 freeze | pass | ✅ | ✅ | 프리즈 중 무응답, 해제 후 60s 내 복귀 | 20261201-221101-89da |
| docker-api | n/a | INSTANCE | petclinic | I2 kill+restart | pass | ✅ | ✅ | 재기동 후 5087ms 만에 복귀 | 20261201-221101-89da |
| docker-api | n/a | INSTANCE | petclinic | I3 cpu-throttle 5% | pass | ✅ | ✅ | 5%코어에서 status=200 (3711ms), 해제 후 복귀 | 20261201-221101-89da |
| docker-api | n/a | INSTANCE | petclinic | I4 memory-pressure 96MB | pass | ✅ | — | OOM-kill 발생, 이후 정상 복귀 | 20261201-221101-89da |

합계: pass 60 / red 14 / N/S 4 / N/A 3 / INVALID 0

## 기준선 대비 변화

기준선 `baseline-2026-08-10`(f2e996b) 대비: 유지(pass) 59 / 유지(red) 11 / 유지(N/A) 3 / 해소 1 / 신규 셀 7

| 도메인 | 서비스 | 시나리오 | 주입기 | 배선 | 기준선 | 현재 | 분류 |
|---|---|---|---|---|---|---|---|
| DB | analytics | S1 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | analytics | S2 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | analytics | S3 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | analytics | S4 | toxiproxy | proxied | red | red | 유지(red) |
| DB | analytics | S5 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | analytics | S6 | jdbc-side | direct | red | red | 유지(red) |
| DB | auth-user | S1 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | auth-user | S2 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | auth-user | S3 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | auth-user | S4 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | auth-user | S5 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | auth-user | S6 | jdbc-side | direct | N/A | N/A | 유지(N/A) |
| DB | community | S1 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | community | S2 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | community | S3 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | community | S4 | toxiproxy | proxied | red | pass | 해소 |
| DB | community | S5 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | community | S6 | jdbc-side | direct | red | red | 유지(red) |
| DB | diary | S1 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | diary | S2 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | diary | S3 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | diary | S4 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | diary | S5 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | diary | S6 | jdbc-side | direct | N/A | N/A | 유지(N/A) |
| DB | mindgraph | S1 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | mindgraph | S2 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | mindgraph | S3 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | mindgraph | S4 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | mindgraph | S5 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | mindgraph | S6 | jdbc-side | direct | N/A | N/A | 유지(N/A) |
| DB | petclinic | S1 | docker-pause | proxied | — | N/S | 신규 셀 |
| DB | petclinic | S1 | toxiproxy | proxied | red | red | 유지(red) |
| DB | petclinic | S1b | docker-pause | proxied | — | red | 신규 셀 |
| DB | petclinic | S1b | docker-pause | direct | — | red | 신규 셀 |
| DB | petclinic | S1b | toxiproxy | proxied | — | red | 신규 셀 |
| DB | petclinic | S2 | docker-pause | proxied | — | N/S | 신규 셀 |
| DB | petclinic | S2 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | petclinic | S3 | docker-pause | proxied | — | N/S | 신규 셀 |
| DB | petclinic | S3 | toxiproxy | proxied | red | red | 유지(red) |
| DB | petclinic | S4 | toxiproxy | proxied | red | red | 유지(red) |
| DB | petclinic | S5 | docker-pause | proxied | — | N/S | 신규 셀 |
| DB | petclinic | S5 | toxiproxy | proxied | pass | pass | 유지(pass) |
| DB | petclinic | S6 | jdbc-side | direct | red | red | 유지(red) |
| KAFKA | analytics | S1 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | analytics | S2 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | analytics | S3 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | analytics | S5 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | analytics | K1 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | analytics | K2 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | community | S1 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | community | S2 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | community | S3 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | community | S5 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | diary | S1 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | diary | S2 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | diary | S3 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | diary | S5 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | mindgraph | S1 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | mindgraph | S2 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | mindgraph | S3 | toxiproxy | proxied | pass | pass | 유지(pass) |
| KAFKA | mindgraph | S5 | toxiproxy | proxied | pass | pass | 유지(pass) |
| REDIS | auth-user | S1 | toxiproxy | proxied | red | red | 유지(red) |
| REDIS | auth-user | S2 | toxiproxy | proxied | pass | pass | 유지(pass) |
| REDIS | auth-user | S3 | toxiproxy | proxied | red | red | 유지(red) |
| REDIS | auth-user | S5 | toxiproxy | proxied | pass | pass | 유지(pass) |
| REDIS | mindgraph | S1 | toxiproxy | proxied | red | red | 유지(red) |
| REDIS | mindgraph | S2 | toxiproxy | proxied | pass | pass | 유지(pass) |
| REDIS | mindgraph | S3 | toxiproxy | proxied | red | red | 유지(red) |
| REDIS | mindgraph | S5 | toxiproxy | proxied | pass | pass | 유지(pass) |
| INSTANCE | auth-user | I1 | docker-api | n/a | pass | pass | 유지(pass) |
| INSTANCE | auth-user | I2 | docker-api | n/a | pass | pass | 유지(pass) |
| INSTANCE | auth-user | I3 | docker-api | n/a | pass | pass | 유지(pass) |
| INSTANCE | auth-user | I4 | docker-api | n/a | pass | pass | 유지(pass) |
| INSTANCE | diary | I1 | docker-api | n/a | pass | pass | 유지(pass) |
| INSTANCE | diary | I2 | docker-api | n/a | pass | pass | 유지(pass) |
| INSTANCE | diary | I3 | docker-api | n/a | pass | pass | 유지(pass) |
| INSTANCE | diary | I4 | docker-api | n/a | pass | pass | 유지(pass) |
| INSTANCE | petclinic | I1 | docker-api | n/a | pass | pass | 유지(pass) |
| INSTANCE | petclinic | I2 | docker-api | n/a | pass | pass | 유지(pass) |
| INSTANCE | petclinic | I3 | docker-api | n/a | pass | pass | 유지(pass) |
| INSTANCE | petclinic | I4 | docker-api | n/a | pass | pass | 유지(pass) |

## 메모

### 2026-11-30 재실행: community S4 `해소` 조사

- **관측**: 기준선(2026-08-10)은 `동시 15req, 응답 11/15, 최대 30000ms`(red)였고, 이번 실행은 `응답 15/15, 최대 24101ms`(pass)다.
- **대상 코드 변화 없음**: `tainted-spring-community`는 2026-07-15 이후 커밋이 없다(이미지 revision `b66562d`). Hikari 설정도 기본값(풀 10, 연결 대기 30초)이다.
- **원인 판단**: S4는 지연 2초를 건 상태에서 동시 15요청을 보내고 30초 프로브 타임아웃으로 판정한다. community의 응답 시간이 이 경계 근처(기준선 30초 초과, 이번 24.1초)에 있어, 실행 환경의 타이밍 편차(Docker Desktop CPU 할당, 커넥션 대기 순서)로 판정이 뒤집혔다. 결함이 고쳐진 것이 아니다.
- **한계와 후속**: S4는 이 대상에서 결정적이지 않다. 2단계 도구 비교에서 S4 셀을 근거로 쓸 때는 여러 번 실행한 분포로 봐야 한다. 시나리오 자체의 결정성 보강(예: 경계에서 먼 판정식, 반복 측정)은 후속 과제다.

### 2026-12-01 2단계 회귀 재실행(run `20261201-093538-d07c`): analytics S4 `해소`

- **변화**: 직전 루트 실행(run `20261130-161828-885e`, pass 60 / red 14 / N/S 4 / N/A 3) 대비 verdict 가 바뀐 셀은 `toxiproxy|proxied|DB|analytics|S4` 하나다. `응답 13/15, 최대 30000ms`(red) → `응답 15/15, 최대 24102ms`(pass). 합계 pass 61 / red 13 / N/S 4 / N/A 3 / INVALID 0.
- **원인 판단**: 위 community S4 와 같은 경계 현상이다. 2단계 도구 비교에서 S4 를 3회 반복했을 때도 Toxiproxy·netem·Pumba·ChaosBlade network 의 응답 수가 시도마다 2~10/15 로 흔들렸다(`docs/tool-comparison/matrix.md` 표 2, ⚠). analytics 코드는 바뀌지 않았고 결함이 고쳐진 것이 아니다.
- **2단계 변경의 영향**: 루트 계획은 81셀 그대로이고(REQ-022), 다른 80셀의 verdict 는 같다. 2단계 코드(설정 필드, 저널 키, 반복 측정, S0·S7)는 루트 실행 판정에 영향을 주지 않았다.
