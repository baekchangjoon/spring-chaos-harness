# 주입기 저널 요약: docker-pause

> 자동 생성(REQ-042) — 원자료 `build/chaos/20261201-221101-89da/journal.jsonl`. 리포트 실행분만 집계한다.

- 주입 지점: `CONTAINER_RUNTIME`
- 추가 권한(cap): 없음
- 추가 컨테이너: 없음
- 서비스 env 기여: 없음

| FaultKind | 건수 | 주입 p50(ms) | 주입 p95(ms) | 복구 p50(ms) | 복구 p95(ms) | 실패 | INVALID | 원복 미확인 |
|---|---|---|---|---|---|---|---|---|
| DOWN_BLACKHOLE | 2 | 28 | 40 | 31 | 35 | 0 | 0 | 0 |

실패 합계: 0
INVALID 합계: 0
