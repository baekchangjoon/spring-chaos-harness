### 2026-11-30 재실행: community S4 `해소` 조사

- **관측**: 기준선(2026-08-10)은 `동시 15req, 응답 11/15, 최대 30000ms`(red)였고, 이번 실행은 `응답 15/15, 최대 24101ms`(pass)다.
- **대상 코드 변화 없음**: `tainted-spring-community`는 2026-07-15 이후 커밋이 없다(이미지 revision `b66562d`). Hikari 설정도 기본값(풀 10, 연결 대기 30초)이다.
- **원인 판단**: S4는 지연 2초를 건 상태에서 동시 15요청을 보내고 30초 프로브 타임아웃으로 판정한다. community의 응답 시간이 이 경계 근처(기준선 30초 초과, 이번 24.1초)에 있어, 실행 환경의 타이밍 편차(Docker Desktop CPU 할당, 커넥션 대기 순서)로 판정이 뒤집혔다. 결함이 고쳐진 것이 아니다.
- **한계와 후속**: S4는 이 대상에서 결정적이지 않다. 2단계 도구 비교에서 S4 셀을 근거로 쓸 때는 여러 번 실행한 분포로 봐야 한다. 시나리오 자체의 결정성 보강(예: 경계에서 먼 판정식, 반복 측정)은 후속 과제다.

### 2026-12-01 2단계 회귀 재실행(run `20261201-093538-d07c`): analytics S4 `해소`

- **변화**: 직전 루트 실행(run `20261130-161828-885e`, pass 60 / red 14 / N/S 4 / N/A 3) 대비 verdict 가 바뀐 셀은 `toxiproxy|proxied|DB|analytics|S4` 하나다. `응답 13/15, 최대 30000ms`(red) → `응답 15/15, 최대 24102ms`(pass). 합계 pass 61 / red 13 / N/S 4 / N/A 3 / INVALID 0.
- **원인 판단**: 위 community S4 와 같은 경계 현상이다. 2단계 도구 비교에서 S4 를 3회 반복했을 때도 Toxiproxy·netem·Pumba·ChaosBlade network 의 응답 수가 시도마다 2~10/15 로 흔들렸다(`docs/tool-comparison/matrix.md` 표 2, ⚠). analytics 코드는 바뀌지 않았고 결함이 고쳐진 것이 아니다.
- **2단계 변경의 영향**: 루트 계획은 81셀 그대로이고(REQ-022), 다른 80셀의 verdict 는 같다. 2단계 코드(설정 필드, 저널 키, 반복 측정, S0·S7)는 루트 실행 판정에 영향을 주지 않았다.

### 2026-12-01 3단계 회귀 재실행(run `20261201-221101-89da`): analytics S4 다시 `red`

- **변화**: 직전 루트 실행(run `20261201-093538-d07c`, pass 61 / red 13 / N/S 4 / N/A 3) 대비 verdict 가 바뀐 셀은 `toxiproxy|proxied|DB|analytics|S4` 하나다. `응답 15/15, 최대 24102ms`(pass) → `응답 13/15, 최대 30000ms`(red). 합계 pass 60 / red 14 / N/S 4 / N/A 3 / INVALID 0으로, 2단계 이전 기준선(run `20261130-161828-885e`)과 같은 분포로 돌아왔다.
- **원인 판단**: 위 두 절과 같은 S4 경계 현상이다. analytics 코드와 S4 시나리오 정의는 바뀌지 않았다. 30초 프로브 타임아웃 근처에서 응답 수가 13/15와 15/15 사이를 오간다. 결함이 새로 생긴 것이 아니다.
- **3단계 변경의 영향**: 루트 계획은 81셀 그대로이고 셀 키 집합도 같다. `meta.json.skipped`는 직전과 같이 빈 목록이다. 다른 80셀의 verdict 는 같다. 3단계 코드(SERVICE 도메인, S8·R1·R2, 자원 시도 러너, 리포트 검증 강화)는 루트 실행 판정에 영향을 주지 않았다. 주입기 저널 표(`docs/injector-journal/*.md`)에는 3단계에서 추가한 INVALID 열이 새로 생겼고, 값은 모두 0이다.

### 2026-12-01 3단계 비교 재실행(run `20261201-212202-0b44`): petclinic netem S3 `red` → `pass`

비교 저장소(`docs/reports/compare-cells.json`)의 셀이다. 루트 리포트와 기준선은 이 실행과 관계없다.

- **변화**: 직전 petclinic 비교 실행(run `20261201-085553-4f95`) 대비 2단계 셀 중 verdict 가 바뀐 셀은 `netem|direct|DB|petclinic|S3` 하나다. `TIMEOUT 15000ms`(red, 응답 없음) → `status=500, 2965ms`(pass). 나머지 2단계 셀 55개의 verdict 는 같다.
- **같은 실행의 대조**: netem 은 S1(연결 거부)과 S3(리셋)을 같은 iptables 규칙(`REJECT --reject-with tcp-reset`)으로 만든다. 같은 실행에서 `netem|direct|DB|petclinic|S1`은 여전히 `TIMEOUT 15000ms`(red)였다. 두 시도 모두 저널상 주입 확인 ACTIVE, 원복 확인 INACTIVE다.
- **원인**: 조사하지 않았다. 저널에는 판정 요청 시점의 커넥션 풀 상태가 남지 않아 저널로는 가릴 수 없다. S3 는 1회 실행 셀(n=1)이고, 같은 규칙의 S1 이 같은 실행에서 다른 결과를 냈으므로 이 셀의 verdict 는 타이밍에 따라 갈리는 것으로 보고(추측), 도구 비교 근거로 쓰지 않는다(selection-guide 는 netem S3 를 "만들 수 있는가"로만 인용한다).

### 2026-12-02 3단계 비교 재실행(run `20261202-004001-bdca`): pumba-stress `--inject-cgroup`, petclinic netem S3 `pass` → `red`

비교 저장소(`docs/reports/compare-cells.json`)의 셀이다. 루트 리포트와 기준선은 이 실행과 관계없다.

- **재실행 이유**: CI run 46677508304에서 pumba-stress 기본 모드의 부하가 GitHub 러너(cgroup v2, systemd 드라이버)의 대상 `docker stats`에 잡히지 않아, 어댑터를 `pumba stress --inject-cgroup`으로 바꿨다(decisions D-39). pumba-stress R1·R2 셀이 바뀐 어댑터에서 나오도록 petclinic 비교 전체를 다시 돌렸다. 셀 70개(PASS 28 / RED 17 / N/S 25), INVALID 시도 0, 누수 0.
- **pumba-stress R1·R2**: 판정은 둘 다 PASS(3회)로 같다. R1 CPU 98~99% → 98~103%, 응답 81~160ms → 113~189ms. R2 메모리 822~823 → 816~817/1024MB, 응답 20~23ms → 18~26ms. 주입 소요는 1873~1896ms로 같고, 첫 시도만 3476ms였다. 다른 자원 도구 셀의 판정도 모두 같다.
- **verdict 변화**: 직전 실행(run `20261201-212202-0b44`) 대비 바뀐 셀은 `netem|direct|DB|petclinic|S3` 하나다. `status=500, 2965ms`(pass) → `무한 hang(>timeout, 무응답)`(red). 직전 절에서 이 셀이 반대 방향(red → pass)으로 바뀐 것을 기록했고, 이번에 그 이전 값으로 돌아왔다. 저널상 주입 확인 ACTIVE, 원복 확인 INACTIVE다. 같은 규칙의 S1은 두 실행 모두 red다.
- **셀의 `harnessSha`**: 이 실행의 셀은 `848b775`를 가리킨다. 실행은 어댑터 수정(`8eb1c73`)을 커밋하기 전 작업 트리에서 돌렸고, 스크립트 수정 시각(00:34:43)이 실행 시작(00:40:01)보다 앞선다. 따라서 pumba-stress R1·R2 셀은 `--inject-cgroup` 어댑터의 결과다.
- **원인 판단**: 조사하지 않았다. netem 어댑터와 S3 정의는 이번 변경과 관계없다(바뀐 것은 pumba-stress 스크립트뿐이다). 이 셀은 n=1이고 실행마다 판정이 갈리므로, 앞 절과 같이 타이밍에 따라 갈리는 셀로 보고(추측) 도구 비교 근거로 쓰지 않는다.
