# 복원력 격차 리포트 (resilience gap report)

> 자동 생성 — 원본은 `docs/reports/gap-cells.json`. 이 파일을 직접 고치지 않는다.
> `red` = 장애에 대한 서비스 대응 미비(발견), `pass` = 최소 합격 신호 충족, `N/S` = 주입기 미지원, `N/A` = 대상에 비적용, `INVALID` = 하니스 측 문제로 판정 불가.
> 최소 합격 = 유한 시간 내 응답(무한 hang 없음) + 복구 후 정상 복귀. 이상 = 503/degraded 등 명시적 대응.

- 마지막 실행: `-` · 설정 `chaos-harness.yaml` · 하니스 `-`

| 주입기 | 배선 | 도메인 | 서비스 | 시나리오 | verdict | 최소신호 | 이상신호 | 근거 | 실행 |
|---|---|---|---|---|---|---|---|---|---|
| toxiproxy | proxied | DB | analytics | S1 down | pass | ✅ | — | status=500 (32ms, 179B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | analytics | S2 latency+3s | pass | ✅ | — | status=200 (9020ms, 36B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | analytics | S3 reset | pass | ✅ | — | status=500 (19ms, 179B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | analytics | S4 pool-exhaust | red | ❌ | — | 동시 15req, 응답 13/15, 최대 30000ms | baseline-2026-08-10 |
| toxiproxy | proxied | DB | analytics | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | baseline-2026-08-10 |
| jdbc-side | direct | DB | analytics | S6 table-lock | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | auth-user | S1 down | pass | ✅ | ✅ | status=503 (10ms, 17B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | auth-user | S2 latency+3s | pass | ✅ | — | status=200 (3010ms, 15B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | auth-user | S3 reset | pass | ✅ | — | status=503 (8ms, 17B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | auth-user | S4 pool-exhaust | pass | ✅ | — | 동시 15req, 응답 15/15, 최대 22032ms | baseline-2026-08-10 |
| toxiproxy | proxied | DB | auth-user | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | baseline-2026-08-10 |
| jdbc-side | direct | DB | auth-user | S6 table-lock | N/A | — | — | N/A: health 엔드포인트(특정 테이블 미조회) | baseline-2026-08-10 |
| toxiproxy | proxied | DB | community | S1 down | pass | ✅ | — | status=500 (37ms, 115B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | community | S2 latency+3s | pass | ✅ | — | status=200 (18020ms, 2B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | community | S3 reset | pass | ✅ | — | status=500 (15ms, 115B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | community | S4 pool-exhaust | red | ❌ | — | 동시 15req, 응답 11/15, 최대 30000ms | baseline-2026-08-10 |
| toxiproxy | proxied | DB | community | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | baseline-2026-08-10 |
| jdbc-side | direct | DB | community | S6 table-lock | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | diary | S1 down | pass | ✅ | ✅ | status=503 (9ms, 17B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | diary | S2 latency+3s | pass | ✅ | — | status=200 (3008ms, 15B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | diary | S3 reset | pass | ✅ | — | status=503 (19ms, 17B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | diary | S4 pool-exhaust | pass | ✅ | ✅ | 동시 15req, 응답 15/15, 최대 14060ms | baseline-2026-08-10 |
| toxiproxy | proxied | DB | diary | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | baseline-2026-08-10 |
| jdbc-side | direct | DB | diary | S6 table-lock | N/A | — | — | N/A: health 엔드포인트(특정 테이블 미조회) | baseline-2026-08-10 |
| toxiproxy | proxied | DB | mindgraph | S1 down | pass | ✅ | ✅ | status=503 (42ms, 17B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | mindgraph | S2 latency+3s | pass | ✅ | — | status=200 (3011ms, 15B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | mindgraph | S3 reset | pass | ✅ | — | status=503 (11ms, 17B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | mindgraph | S4 pool-exhaust | pass | ✅ | — | 동시 15req, 응답 15/15, 최대 18023ms | baseline-2026-08-10 |
| toxiproxy | proxied | DB | mindgraph | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | baseline-2026-08-10 |
| jdbc-side | direct | DB | mindgraph | S6 table-lock | N/A | — | — | N/A: health 엔드포인트(특정 테이블 미조회) | baseline-2026-08-10 |
| toxiproxy | proxied | DB | petclinic | S1 down | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | petclinic | S2 latency+3s | pass | ✅ | — | status=200 (39068ms, 4616B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | petclinic | S3 reset | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | DB | petclinic | S4 pool-exhaust | red | ❌ | — | 동시 15req, 응답 2/15, 최대 30000ms | baseline-2026-08-10 |
| toxiproxy | proxied | DB | petclinic | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | baseline-2026-08-10 |
| jdbc-side | direct | DB | petclinic | S6 table-lock | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | analytics | S1 down | pass | ✅ | — | status=200 (6ms, 36B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | analytics | S2 latency+3s | pass | ✅ | — | status=200 (6ms, 36B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | analytics | S3 reset | pass | ✅ | ✅ | status=200 (4ms, 36B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | analytics | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | analytics | K1 consume-chain | pass | ✅ | ✅ | 발행 1건이 60s 내 집계 반영(totalPoints 0→1) | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | analytics | K2 catch-up-after-outage | pass | ✅ | ✅ | 장애 중 발행분을 복구 후 90s 내 따라잡음 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | community | S1 down | pass | ✅ | — | status=200 (6ms, 2B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | community | S2 latency+3s | pass | ✅ | — | status=200 (7ms, 2B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | community | S3 reset | pass | ✅ | ✅ | status=200 (6ms, 2B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | community | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | diary | S1 down | pass | ✅ | — | status=200 (6ms, 15B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | diary | S2 latency+3s | pass | ✅ | — | status=200 (5ms, 15B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | diary | S3 reset | pass | ✅ | ✅ | status=200 (7ms, 15B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | diary | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | mindgraph | S1 down | pass | ✅ | — | status=200 (22ms, 15B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | mindgraph | S2 latency+3s | pass | ✅ | — | status=200 (7ms, 15B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | mindgraph | S3 reset | pass | ✅ | ✅ | status=200 (12ms, 15B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | KAFKA | mindgraph | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | baseline-2026-08-10 |
| toxiproxy | proxied | REDIS | auth-user | S1 down | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | REDIS | auth-user | S2 latency+3s | pass | ✅ | — | status=200 (3012ms, 15B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | REDIS | auth-user | S3 reset | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | REDIS | auth-user | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | baseline-2026-08-10 |
| toxiproxy | proxied | REDIS | mindgraph | S1 down | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | REDIS | mindgraph | S2 latency+3s | pass | ✅ | — | status=200 (3010ms, 15B), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | REDIS | mindgraph | S3 reset | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 | baseline-2026-08-10 |
| toxiproxy | proxied | REDIS | mindgraph | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 | baseline-2026-08-10 |
| docker-api | n/a | INSTANCE | auth-user | I1 freeze | pass | ✅ | ✅ | 프리즈 중 무응답, 해제 후 60s 내 복귀 | baseline-2026-08-10 |
| docker-api | n/a | INSTANCE | auth-user | I2 kill+restart | pass | ✅ | ✅ | 재기동 후 4640ms 만에 복귀 | baseline-2026-08-10 |
| docker-api | n/a | INSTANCE | auth-user | I3 cpu-throttle 5% | pass | ✅ | ✅ | 5%코어에서 status=200 (402ms), 해제 후 복귀 | baseline-2026-08-10 |
| docker-api | n/a | INSTANCE | auth-user | I4 memory-pressure 96MB | pass | ✅ | — | OOM-kill 발생, 이후 정상 복귀 | baseline-2026-08-10 |
| docker-api | n/a | INSTANCE | diary | I1 freeze | pass | ✅ | ✅ | 프리즈 중 무응답, 해제 후 60s 내 복귀 | baseline-2026-08-10 |
| docker-api | n/a | INSTANCE | diary | I2 kill+restart | pass | ✅ | ✅ | 재기동 후 4857ms 만에 복귀 | baseline-2026-08-10 |
| docker-api | n/a | INSTANCE | diary | I3 cpu-throttle 5% | pass | ✅ | ✅ | 5%코어에서 status=200 (104ms), 해제 후 복귀 | baseline-2026-08-10 |
| docker-api | n/a | INSTANCE | diary | I4 memory-pressure 96MB | pass | ✅ | — | OOM-kill 발생, 이후 정상 복귀 | baseline-2026-08-10 |
| docker-api | n/a | INSTANCE | petclinic | I1 freeze | pass | ✅ | ✅ | 프리즈 중 무응답, 해제 후 60s 내 복귀 | baseline-2026-08-10 |
| docker-api | n/a | INSTANCE | petclinic | I2 kill+restart | pass | ✅ | ✅ | 재기동 후 5679ms 만에 복귀 | baseline-2026-08-10 |
| docker-api | n/a | INSTANCE | petclinic | I3 cpu-throttle 5% | pass | ✅ | ✅ | 5%코어에서 status=200 (2656ms), 해제 후 복귀 | baseline-2026-08-10 |
| docker-api | n/a | INSTANCE | petclinic | I4 memory-pressure 96MB | pass | ✅ | — | OOM-kill 발생, 이후 정상 복귀 | baseline-2026-08-10 |

합계: pass 59 / red 12 / N/S 0 / N/A 3 / INVALID 0

## 기준선 대비 변화

기준선 `baseline-2026-08-10`(f2e996b) 대비: 미실행 74

| 도메인 | 서비스 | 시나리오 | 주입기 | 배선 | 기준선 | 현재 | 분류 |
|---|---|---|---|---|---|---|---|
| DB | analytics | S1 | toxiproxy | proxied | pass | — | 미실행 |
| DB | analytics | S2 | toxiproxy | proxied | pass | — | 미실행 |
| DB | analytics | S3 | toxiproxy | proxied | pass | — | 미실행 |
| DB | analytics | S4 | toxiproxy | proxied | red | — | 미실행 |
| DB | analytics | S5 | toxiproxy | proxied | pass | — | 미실행 |
| DB | analytics | S6 | jdbc-side | direct | red | — | 미실행 |
| DB | auth-user | S1 | toxiproxy | proxied | pass | — | 미실행 |
| DB | auth-user | S2 | toxiproxy | proxied | pass | — | 미실행 |
| DB | auth-user | S3 | toxiproxy | proxied | pass | — | 미실행 |
| DB | auth-user | S4 | toxiproxy | proxied | pass | — | 미실행 |
| DB | auth-user | S5 | toxiproxy | proxied | pass | — | 미실행 |
| DB | auth-user | S6 | jdbc-side | direct | N/A | — | 미실행 |
| DB | community | S1 | toxiproxy | proxied | pass | — | 미실행 |
| DB | community | S2 | toxiproxy | proxied | pass | — | 미실행 |
| DB | community | S3 | toxiproxy | proxied | pass | — | 미실행 |
| DB | community | S4 | toxiproxy | proxied | red | — | 미실행 |
| DB | community | S5 | toxiproxy | proxied | pass | — | 미실행 |
| DB | community | S6 | jdbc-side | direct | red | — | 미실행 |
| DB | diary | S1 | toxiproxy | proxied | pass | — | 미실행 |
| DB | diary | S2 | toxiproxy | proxied | pass | — | 미실행 |
| DB | diary | S3 | toxiproxy | proxied | pass | — | 미실행 |
| DB | diary | S4 | toxiproxy | proxied | pass | — | 미실행 |
| DB | diary | S5 | toxiproxy | proxied | pass | — | 미실행 |
| DB | diary | S6 | jdbc-side | direct | N/A | — | 미실행 |
| DB | mindgraph | S1 | toxiproxy | proxied | pass | — | 미실행 |
| DB | mindgraph | S2 | toxiproxy | proxied | pass | — | 미실행 |
| DB | mindgraph | S3 | toxiproxy | proxied | pass | — | 미실행 |
| DB | mindgraph | S4 | toxiproxy | proxied | pass | — | 미실행 |
| DB | mindgraph | S5 | toxiproxy | proxied | pass | — | 미실행 |
| DB | mindgraph | S6 | jdbc-side | direct | N/A | — | 미실행 |
| DB | petclinic | S1 | toxiproxy | proxied | red | — | 미실행 |
| DB | petclinic | S2 | toxiproxy | proxied | pass | — | 미실행 |
| DB | petclinic | S3 | toxiproxy | proxied | red | — | 미실행 |
| DB | petclinic | S4 | toxiproxy | proxied | red | — | 미실행 |
| DB | petclinic | S5 | toxiproxy | proxied | pass | — | 미실행 |
| DB | petclinic | S6 | jdbc-side | direct | red | — | 미실행 |
| KAFKA | analytics | S1 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | analytics | S2 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | analytics | S3 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | analytics | S5 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | analytics | K1 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | analytics | K2 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | community | S1 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | community | S2 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | community | S3 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | community | S5 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | diary | S1 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | diary | S2 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | diary | S3 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | diary | S5 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | mindgraph | S1 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | mindgraph | S2 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | mindgraph | S3 | toxiproxy | proxied | pass | — | 미실행 |
| KAFKA | mindgraph | S5 | toxiproxy | proxied | pass | — | 미실행 |
| REDIS | auth-user | S1 | toxiproxy | proxied | red | — | 미실행 |
| REDIS | auth-user | S2 | toxiproxy | proxied | pass | — | 미실행 |
| REDIS | auth-user | S3 | toxiproxy | proxied | red | — | 미실행 |
| REDIS | auth-user | S5 | toxiproxy | proxied | pass | — | 미실행 |
| REDIS | mindgraph | S1 | toxiproxy | proxied | red | — | 미실행 |
| REDIS | mindgraph | S2 | toxiproxy | proxied | pass | — | 미실행 |
| REDIS | mindgraph | S3 | toxiproxy | proxied | red | — | 미실행 |
| REDIS | mindgraph | S5 | toxiproxy | proxied | pass | — | 미실행 |
| INSTANCE | auth-user | I1 | docker-api | n/a | pass | — | 미실행 |
| INSTANCE | auth-user | I2 | docker-api | n/a | pass | — | 미실행 |
| INSTANCE | auth-user | I3 | docker-api | n/a | pass | — | 미실행 |
| INSTANCE | auth-user | I4 | docker-api | n/a | pass | — | 미실행 |
| INSTANCE | diary | I1 | docker-api | n/a | pass | — | 미실행 |
| INSTANCE | diary | I2 | docker-api | n/a | pass | — | 미실행 |
| INSTANCE | diary | I3 | docker-api | n/a | pass | — | 미실행 |
| INSTANCE | diary | I4 | docker-api | n/a | pass | — | 미실행 |
| INSTANCE | petclinic | I1 | docker-api | n/a | pass | — | 미실행 |
| INSTANCE | petclinic | I2 | docker-api | n/a | pass | — | 미실행 |
| INSTANCE | petclinic | I3 | docker-api | n/a | pass | — | 미실행 |
| INSTANCE | petclinic | I4 | docker-api | n/a | pass | — | 미실행 |
