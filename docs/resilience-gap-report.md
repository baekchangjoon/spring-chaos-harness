# 복원력 격차 리포트 (resilience gap report)

> 자동 생성(REQ-008). `red` = DB 장애에 대한 서비스 대응 미비(발견), `pass` = 최소 합격 신호 충족.
> 최소 합격 = 유한 시간 내 응답(무한 hang 없음) + 복구 후 정상 복귀. 이상 = 503/degraded 등 명시적 대응.

| 서비스 | 시나리오 | verdict | 최소신호 | 이상신호 | 근거 |
|---|---|---|---|---|---|
| diary | S1 db-down | pass | ✅ | ✅ | status=503 (9ms), baseline=200 |
| diary | S2 latency+3s | pass | ✅ | — | status=200 (3008ms), baseline=200 |
| diary | S3 reset | pass | ✅ | — | status=503 (15ms), baseline=200 |
| diary | S4 pool-exhaust | pass | ✅ | ✅ | 동시 15req, 응답 15/15, 최대 14087ms |
| diary | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| analytics | S1 db-down | pass | ✅ | — | status=500 (31ms), baseline=200 |
| analytics | S2 latency+3s | pass | ✅ | — | status=200 (9041ms), baseline=200 |
| analytics | S3 reset | pass | ✅ | — | status=500 (22ms), baseline=200 |
| analytics | S4 pool-exhaust | red | ❌ | — | 동시 15req, 응답 13/15, 최대 30000ms |
| analytics | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| mindgraph | S1 db-down | pass | ✅ | ✅ | status=503 (15ms), baseline=200 |
| mindgraph | S2 latency+3s | pass | ✅ | — | status=200 (3014ms), baseline=200 |
| mindgraph | S3 reset | pass | ✅ | — | status=503 (16ms), baseline=200 |
| mindgraph | S4 pool-exhaust | pass | ✅ | — | 동시 15req, 응답 15/15, 최대 26097ms |
| mindgraph | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| auth-user | S1 db-down | pass | ✅ | ✅ | status=503 (18ms), baseline=200 |
| auth-user | S2 latency+3s | pass | ✅ | — | status=200 (3016ms), baseline=200 |
| auth-user | S3 reset | pass | ✅ | — | status=503 (4ms), baseline=200 |
| auth-user | S4 pool-exhaust | pass | ✅ | ✅ | 동시 15req, 응답 15/15, 최대 4043ms |
| auth-user | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| community | S1 db-down | pass | ✅ | — | status=500 (24ms), baseline=200 |
| community | S2 latency+3s | pass | ✅ | — | status=200 (18039ms), baseline=200 |
| community | S3 reset | pass | ✅ | — | status=500 (9ms), baseline=200 |
| community | S4 pool-exhaust | pass | ✅ | — | 동시 15req, 응답 15/15, 최대 26099ms |
| community | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |
| petclinic | S1 db-down | pass | ✅ | — | status=200 (12ms), baseline=200 |
| petclinic | S2 latency+3s | pass | ✅ | — | status=200 (10ms), baseline=200 |
| petclinic | S3 reset | pass | ✅ | ✅ | status=200 (11ms), baseline=200 |
| petclinic | S4 pool-exhaust | pass | ✅ | ✅ | 동시 15req, 응답 15/15, 최대 28ms |
| petclinic | S5 recover | pass | ✅ | ✅ | 복구 후 status=200 복귀 |

합계: 30개 셀, red 1개(격차).
