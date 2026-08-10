# 복원력 격차 리포트 (resilience gap report)

> 자동 생성(REQ-008). `red` = 인프라 장애에 대한 서비스 대응 미비(발견), `pass` = 최소 합격 신호 충족.
> 최소 합격 = 유한 시간 내 응답(무한 hang 없음) + 복구 후 정상 복귀. 이상 = 503/degraded 등 명시적 대응.

| 도메인 | 서비스 | 시나리오 | verdict | 최소신호 | 이상신호 | 근거 |
|---|---|---|---|---|---|---|
| DB | analytics | S1 down | pass | ✅ | — | status=500 (32ms, 179B), baseline=200 |
| DB | analytics | S2 latency+3s | pass | ✅ | — | status=200 (9020ms, 36B), baseline=200 |
| DB | analytics | S3 reset | pass | ✅ | — | status=500 (19ms, 179B), baseline=200 |
| DB | analytics | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| DB | analytics | S4 pool-exhaust | red | ❌ | — | 동시 15req, 응답 13/15, 최대 30000ms |
| DB | analytics | S6 table-lock | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 |
| DB | auth-user | S1 down | pass | ✅ | ✅ | status=503 (10ms, 17B), baseline=200 |
| DB | auth-user | S2 latency+3s | pass | ✅ | — | status=200 (3010ms, 15B), baseline=200 |
| DB | auth-user | S3 reset | pass | ✅ | — | status=503 (8ms, 17B), baseline=200 |
| DB | auth-user | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| DB | auth-user | S4 pool-exhaust | pass | ✅ | — | 동시 15req, 응답 15/15, 최대 22032ms |
| DB | auth-user | S6 table-lock | pass | ✅ | — | N/A: health 엔드포인트(특정 테이블 미조회) |
| DB | community | S1 down | pass | ✅ | — | status=500 (37ms, 115B), baseline=200 |
| DB | community | S2 latency+3s | pass | ✅ | — | status=200 (18020ms, 2B), baseline=200 |
| DB | community | S3 reset | pass | ✅ | — | status=500 (15ms, 115B), baseline=200 |
| DB | community | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| DB | community | S4 pool-exhaust | red | ❌ | — | 동시 15req, 응답 11/15, 최대 30000ms |
| DB | community | S6 table-lock | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 |
| DB | diary | S1 down | pass | ✅ | ✅ | status=503 (9ms, 17B), baseline=200 |
| DB | diary | S2 latency+3s | pass | ✅ | — | status=200 (3008ms, 15B), baseline=200 |
| DB | diary | S3 reset | pass | ✅ | — | status=503 (19ms, 17B), baseline=200 |
| DB | diary | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| DB | diary | S4 pool-exhaust | pass | ✅ | ✅ | 동시 15req, 응답 15/15, 최대 14060ms |
| DB | diary | S6 table-lock | pass | ✅ | — | N/A: health 엔드포인트(특정 테이블 미조회) |
| DB | mindgraph | S1 down | pass | ✅ | ✅ | status=503 (42ms, 17B), baseline=200 |
| DB | mindgraph | S2 latency+3s | pass | ✅ | — | status=200 (3011ms, 15B), baseline=200 |
| DB | mindgraph | S3 reset | pass | ✅ | — | status=503 (11ms, 17B), baseline=200 |
| DB | mindgraph | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| DB | mindgraph | S4 pool-exhaust | pass | ✅ | — | 동시 15req, 응답 15/15, 최대 18023ms |
| DB | mindgraph | S6 table-lock | pass | ✅ | — | N/A: health 엔드포인트(특정 테이블 미조회) |
| DB | petclinic | S1 down | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 |
| DB | petclinic | S2 latency+3s | pass | ✅ | — | status=200 (39068ms, 4616B), baseline=200 |
| DB | petclinic | S3 reset | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 |
| DB | petclinic | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| DB | petclinic | S4 pool-exhaust | red | ❌ | — | 동시 15req, 응답 2/15, 최대 30000ms |
| DB | petclinic | S6 table-lock | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 |
| INSTANCE | auth-user | I1 freeze | pass | ✅ | ✅ | 프리즈 중 무응답, 해제 후 60s 내 복귀 |
| INSTANCE | auth-user | I2 kill+restart | pass | ✅ | ✅ | 재기동 후 4640ms 만에 복귀 |
| INSTANCE | auth-user | I3 cpu-throttle 5% | pass | ✅ | ✅ | 5%코어에서 status=200 (402ms), 해제 후 복귀 |
| INSTANCE | auth-user | I4 memory-pressure 96MB | pass | ✅ | — | OOM-kill 발생, 이후 정상 복귀 |
| INSTANCE | diary | I1 freeze | pass | ✅ | ✅ | 프리즈 중 무응답, 해제 후 60s 내 복귀 |
| INSTANCE | diary | I2 kill+restart | pass | ✅ | ✅ | 재기동 후 4857ms 만에 복귀 |
| INSTANCE | diary | I3 cpu-throttle 5% | pass | ✅ | ✅ | 5%코어에서 status=200 (104ms), 해제 후 복귀 |
| INSTANCE | diary | I4 memory-pressure 96MB | pass | ✅ | — | OOM-kill 발생, 이후 정상 복귀 |
| INSTANCE | petclinic | I1 freeze | pass | ✅ | ✅ | 프리즈 중 무응답, 해제 후 60s 내 복귀 |
| INSTANCE | petclinic | I2 kill+restart | pass | ✅ | ✅ | 재기동 후 5679ms 만에 복귀 |
| INSTANCE | petclinic | I3 cpu-throttle 5% | pass | ✅ | ✅ | 5%코어에서 status=200 (2656ms), 해제 후 복귀 |
| INSTANCE | petclinic | I4 memory-pressure 96MB | pass | ✅ | — | OOM-kill 발생, 이후 정상 복귀 |
| KAFKA | analytics | S1 down | pass | ✅ | — | status=200 (6ms, 36B), baseline=200 |
| KAFKA | analytics | S2 latency+3s | pass | ✅ | — | status=200 (6ms, 36B), baseline=200 |
| KAFKA | analytics | S3 reset | pass | ✅ | ✅ | status=200 (4ms, 36B), baseline=200 |
| KAFKA | analytics | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| KAFKA | analytics | K1 consume-chain | pass | ✅ | ✅ | 발행 1건이 60s 내 집계 반영(totalPoints 0→1) |
| KAFKA | analytics | K2 catch-up-after-outage | pass | ✅ | ✅ | 장애 중 발행분을 복구 후 90s 내 따라잡음 |
| KAFKA | community | S1 down | pass | ✅ | — | status=200 (6ms, 2B), baseline=200 |
| KAFKA | community | S2 latency+3s | pass | ✅ | — | status=200 (7ms, 2B), baseline=200 |
| KAFKA | community | S3 reset | pass | ✅ | ✅ | status=200 (6ms, 2B), baseline=200 |
| KAFKA | community | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| KAFKA | diary | S1 down | pass | ✅ | — | status=200 (6ms, 15B), baseline=200 |
| KAFKA | diary | S2 latency+3s | pass | ✅ | — | status=200 (5ms, 15B), baseline=200 |
| KAFKA | diary | S3 reset | pass | ✅ | ✅ | status=200 (7ms, 15B), baseline=200 |
| KAFKA | diary | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| KAFKA | mindgraph | S1 down | pass | ✅ | — | status=200 (22ms, 15B), baseline=200 |
| KAFKA | mindgraph | S2 latency+3s | pass | ✅ | — | status=200 (7ms, 15B), baseline=200 |
| KAFKA | mindgraph | S3 reset | pass | ✅ | ✅ | status=200 (12ms, 15B), baseline=200 |
| KAFKA | mindgraph | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| REDIS | auth-user | S1 down | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 |
| REDIS | auth-user | S2 latency+3s | pass | ✅ | — | status=200 (3012ms, 15B), baseline=200 |
| REDIS | auth-user | S3 reset | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 |
| REDIS | auth-user | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| REDIS | mindgraph | S1 down | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 |
| REDIS | mindgraph | S2 latency+3s | pass | ✅ | — | status=200 (3010ms, 15B), baseline=200 |
| REDIS | mindgraph | S3 reset | red | ❌ | — | 무한 hang(>timeout, 무응답), baseline=200 |
| REDIS | mindgraph | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |

합계: 74개 셀, red 12개(격차).
