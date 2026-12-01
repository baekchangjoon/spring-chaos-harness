# 도구 비교 결정 기록

> 사용자 지시(2026-11-30): "완료까지 네 추천으로 자율적으로 진행하고 선택과 그 선택의 근거를 남겨줘."
> 이 문서는 그 지시에 따라 내린 선택과 근거, 틀렸을 때의 비용을 남긴다. 사용자가 직접 정한 것은 "사용자 결정"으로 표시한다.
> D-1~D-30은 2단계(의존성 경로 도구 비교), D-31~D-38은 3단계(자원 장애 도구 비교와 비교 범위 확장) 결정이다. 3단계 결정은 [아래 절](#3단계-결정2026-12-01)에 있다.

| ID | 선택 | 근거 | 대안과 기각 이유 | 틀렸을 때 비용 |
|---|---|---|---|---|
| U-1 | (사용자 결정) CM4SB는 빌드 산출물에 덧붙인 변형 이미지로 넣는다 | 대상 소스를 바꾸지 않는다 | 소스 의존성 추가(fork 브랜치) | — |
| U-2 | (사용자 결정) 계층별 단계 진행(A안) | — | 도구별 완결(B), 넓게 얕게(C) | — |
| D-A | 설계 문서(개정 2)를 사용자 대신 승인하고 요구사항명세로 진행 | 사용자 지시 "완료까지 네 추천으로 자율 진행". 3벤더 리뷰(대체 포함) 3회 반영 후 남은 critical 없음 | 사용자 승인 대기 — 지시와 어긋남 | 사용자가 다른 범위를 원했다면 PR 리뷰 단계에서 되돌림 |
| D-B | 구현은 인라인 실행(executing-plans) + 마지막 전체 브랜치 리뷰 | 1단계와 같은 방식이 ledger로 압축 후에도 복구됐다. 태스크 간 인터페이스 의존이 커서(설정→주입기→스택→러너) 한 컨텍스트에서 이어 가는 편이 서브에이전트마다 코드베이스를 다시 읽는 것보다 싸다 | 서브에이전트 구동 — 태스크마다 리뷰가 붙지만 비용 2배 이상 | 태스크별 독립 리뷰가 없어 결함이 마지막 리뷰까지 남을 수 있음 |
| D-0 | 사전 검증 spike를 설계 전에 수행 | ChaosBlade JVM attach·CM4SB 재패키징은 실패 위험이 커서 설계 전 확인이 필요 | 설계 후 구현 중 확인 — 설계를 다시 써야 할 위험 | spike 시간(약 40분) |
| D-1 | netns 계열 도구는 의존성(DB/Redis) 컨테이너의 netns에 장애를 건다 | 서비스 netns에 걸면 하니스의 HTTP 판정 요청도 지연돼 판정이 오염된다. 의존성 포트로 범위를 좁힐 수 있다 | 서비스 netns + 목적지 IP 필터 — 필터 구성이 도구마다 달라 비교가 어려움 | 의존성이 다른 클라이언트도 상대하는 환경에서는 영향 범위가 넓어짐(하니스 스택에서는 서비스만 클라이언트) |
| D-2 | `CALL_ERROR` 장애와 S7 시나리오를 추가, DB 기본 시나리오에는 넣지 않음 | 앱 내부 도구만 만들 수 있는 장애를 데이터로 남겨야 계층 차이가 보인다. 기본에 넣으면 기존 대상에 NS 셀이 대량 생겨 기준선 비교가 흐려진다 | CALL_ERROR를 RESET으로 근사 — 의미가 달라 오도 | S7을 기본 실행에서 놓침(비교 설정에서 명시) |
| D-3 | 매트릭스는 셀 저장소에서 생성하고 "주입 단위" 열을 둔다 | spike에서 같은 3000ms가 3초~42초로 갈렸다. 단위를 숨기면 데이터가 오도한다 | 사람이 쓰는 표 — 실행과 어긋날 위험 | 생성기 유지 비용 |
| D-4 | 모든 새 어댑터에 verify를 두고 확인 방식을 independent/self-reported로 기록(개정 1) | ChaosBlade `mysql delay`가 success를 돌려주고 무효였다 | 도구 응답 신뢰 — 거짓 주입 셀 발생 | 어댑터 작성 비용 증가 |
| D-5 | 새 도구는 command 주입기 + 레포 안 어댑터 스크립트로 연결 | 도구의 실제 쉘 사용법이 그대로 비교 데이터가 되고, 사용자가 같은 방식으로 도구를 추가할 수 있다. Java 변경을 SPI 확장 몇 개로 한정 | 도구별 Java 주입기 — 쉘 사용 경험이 드러나지 않고 코드량 증가 | 스크립트의 오류 처리 품질이 Java보다 약할 수 있음(테스트로 보완) |
| D-6 | 앱 내부 도구(CM4SB, ChaosBlade JVM)는 petclinic 변형 이미지(`-cm4sb`, `-cbjvm`)로만 넣는다 | tainted는 Boot 3.4.1이라 CM4SB 버전이 달라 별도 검증이 필요하다. 공개 대상 하나로 재현 가능한 데이터를 먼저 만든다 | 모든 대상에 적용 — 변형 6개 × 버전 검증 | 앱 내부 도구 데이터가 대상 1개로 한정 |
| D-7 | Chaos Toolkit은 주입기가 아니라 실험기로 비교, 결과는 별도 저장소 | CTK는 장애를 직접 만들지 않고 가설·롤백을 묶는 도구다. 판정 체계(tolerance)가 하니스(최소/이상)와 달라 같은 셀에 섞으면 오해 | command 주입기로 `chaos run` 감싸기 — CTK의 가치(가설·롤백)가 사라짐 | 표가 하나 더 생김 |
| D-8 | S1b·S2·S4만 3회 반복, 셀에 attempts 기록, 어느 시도든 RED면 RED(개정 1) | DROP이 30s/500과 45s/무응답으로 갈렸고, 1단계 S4는 비결정적, S2는 40초 프로브 경계(39~42초)에 걸린다. "2/3 PASS"를 PASS로 보고하면 결함 신호가 숨는다 | 최빈값(초안) — 33% 실패가 PASS로 보고됨 / 전체 3회 — 실행 시간 3배 | 다른 시나리오의 흔들림을 놓칠 수 있음, 흔들리는 셀은 항상 RED로 보여 보수적 |
| D-9 | INSTANCE 도메인 도구 비교(ChaosBlade cpu/mem, stress-ng)는 3단계로 미룸 | 1단계에서 I1~I4는 SPI 밖이다. SPI로 옮기는 변경이 커서 의존성 경로 비교와 섞으면 범위가 두 배가 된다 | 2단계에 포함 | ChaosBlade의 강점(호스트 자원 장애) 데이터가 이번 비교에 없음 — 선택 가이드에 공백으로 명시 |
| D-10 | command 주입기 "모든 FaultKind 명시" 규칙 유지, 기존 설정에 `CALL_ERROR: unsupported` 추가 | 1단계 엄격 규칙(누락을 실수로 보지 않음)을 지킨다 | 새 종류는 생략 시 unsupported — 규칙에 예외가 생김 | 외부 사용자의 기존 설정이 로드 실패(README에 기록) |
| D-11 | 새 주입기 자체 검증·변형 빌드·비교 실행은 PR 게이트가 아닌 별도 CI job(수동 + 주 1회), 산출물은 아티팩트(개정 1) | 비교 실행은 수십 분이고 netem은 amd64 러너 커널 모듈에 의존할 수 있다. PR 게이트는 단위 테스트와 compare 설정 검증 | PR마다 실행 — CI 시간 증가 | 비교 회귀를 늦게 발견 |
| D-12 | ChaosBlade 1.8.2 사용(조사 문서의 1.7.4 대신) | 2026-10-15 최신 릴리스, arm64 tarball 제공 | 1.7.4 | — |
| D-13 | Pumba는 `--jitter 0`을 명시 | 기본값에 지터 10ms·상관 20%가 붙어 다른 도구와 조건이 달라진다 | 기본값 사용 | — |
| D-14 | ChaosBlade JVM 지연 대상은 `ClientPreparedStatement.executeQuery` | 전용 mysql 플러그인이 connector-j 9.5에서 무효. petclinic `/owners`는 조회 쿼리 경로 | `execute*` 전체 — 클래스·메서드 패턴 지정이 도구에서 단일 메서드만 받음 | 쓰기 경로 장애는 재현 안 됨(판정 요청이 조회라 영향 없음) |
| D-15 | 판정 프로브 타임아웃(15/40/30초)을 바꾸지 않는다 | 바꾸면 기준선 74셀과 비교가 깨진다. 경계 근처 값은 boundary 표식으로 드러낸다 | S2 타임아웃 상향 — 기준선 무효화 | 15초 판정에서 DROP의 두 갈래(30s 500 / 45s 무응답)가 구분되지 않음(usage-notes에만 남음) |
| D-16 | S5는 DOWN_REFUSE 고정 유지 | 기준선 S5 셀과 호환. 복구 동작은 모든 SPI 셀의 원복 소요·원복 확인으로 보완 | S5를 "주입기 대표 장애로 복구"로 일반화 — 기준선 셀 의미 변경 | 복구 시나리오 데이터가 7종 중 2종에만 있음 |
| D-17 | 무장애 시나리오 S0 추가(비교 설정에서만) | 변형 이미지(JDK 런타임, PropertiesLauncher, CM4SB watcher)의 교란을 측정해야 도구 효과와 이미지 효과를 나눌 수 있다 | usage-notes에만 기록 — 데이터 없음 | 셀 7개 추가 |
| D-18 | REQ-020 개정: 주입기마다 `selfTest: infra|service` 중 하나의 self-test를 반드시 돈다 | 앱 내부·서비스 변수 주입기는 서비스 없는 infra 스택에서 검증할 수 없다(로더가 거부) | infra self-test 유지 — 앱 내부 도구 연결 불가 | 서비스 self-test가 PR 게이트 밖(비교 job)이라 회귀 발견이 늦음 |
| D-19 | command 주입기에 `prepare`(1회 준비) 훅 추가 | `blade prepare jvm`(~6초)·사이드카 생성이 첫 주입 소요에 섞이면 주입 소요 비교가 오도된다 | 첫 주입에 포함 — 지표 오염 | 훅 하나 추가 |
| D-20 | 도구 보조 컨테이너는 스택 라벨 스윕 + Pumba tc 보조 컨테이너는 ancestor·NetworkMode로 한정 스윕 + JVM shutdown hook | Pumba 보조 컨테이너는 라벨을 줄 수 없고, `docker run -d` 컨테이너는 Ryuk이 회수하지 않는다 | cleanup 스크립트만 신뢰 — 실패 경로 누수 | 스윕 로직 유지 비용 |
| D-21 | 비공개 대상(auth-user) 셀도 matrix.md에 싣는다 | 기존 gap 리포트가 이미 같은 정보를 싣고 있어 새 노출이 아니다 | 제외 — 네트워크 계층 교차 검증 데이터가 문서에서 빠짐 | — |
| D-22 | amd64 CI smoke를 설계 단계에서 먼저 실행(구현 첫 태스크에서 앞당김) → 7종 모두 동작 확인, 로컬 전용 분리 없음 | spike는 arm64 Docker Desktop만 확인했다. 결과가 설계(6.9 분리 여부)를 바꾸므로 먼저 확인 | 구현 중 확인 — 설계 재작성 위험 | throwaway 브랜치 push 1회(삭제함) |

| D-23 | 비교 실행은 별도 셀 저장소 `docs/reports/compare-cells.json`에 쌓고, gap 리포트·저널 요약 렌더링을 끈다(설정 최상위 `report`) | 같은 셀 키(`toxiproxy|proxied|DB|petclinic|S2` 등)가 기준선과 겹쳐, 반복 집계(any-RED)가 기준선 대비 "신규 red"로 오분류되고 compare 실행이 gap 리포트를 petclinic 뷰로 덮는다 | 같은 저장소 + 표식 — 기준선 분류·렌더링 규칙이 복잡해짐 | 비교 데이터와 회귀 데이터가 두 저장소로 나뉨 |
| D-24 | auth-user 교차 실행은 루트 설정이 아닌 `config/compare-authuser-local.yaml`(로컬 전용 참고 데이터) | 루트 설정에 `selfTest: service` 주입기를 넣으면 tainted 게이트에 새 의존(도구·커널)이 들어오고 REQ-022(81셀)가 깨진다 | 루트에 추가 + 태그 분리 — 계획 셀 수 변경은 남음 | 교차 실행이 수용 테스트 밖 |

## 개정 2 리뷰 처리(2026-11-30, Gemini 슬롯 대체 Claude Fable 재리뷰 17건)

| 지적 | 처리 |
|---|---|
| I1 저널 키 부족·불변식 범위 | 반영: `JournalEntry`에 domain·wiring·attempt, 셀 키 매칭, NS·abort 0행 |
| I2 루트 설정의 service self-test가 게이트에서 돎 | 반영: 별도 태그 `ServiceSelfTest` + auth-user를 로컬 전용 설정으로(D-24) |
| I3 prepare 범위와 사이드카 생성 모순 | 반영: `prepare`/`cleanup`에 `scope: stack|dependency` |
| I4 루트 81셀·skipped 계약 | 반영: 루트 불변(D-24), CTK skip은 ctk-results.json에 |
| I5 REQ 번호 귀속 오류 | 반영: 6.0 표를 REQ-020·024~026·036/059 기준으로 재작성 |
| I6 S4 attempts 스키마 | 반영: 유형별 시도 스키마·flaky·boundary 기준 |
| I7 compare 실행이 gap 리포트를 덮음 | 반영: `report.gapReport: false`, 별도 저장소(D-23) |
| I8 매트릭스 배선 좌표 | 반영: 열=(주입기, 배선), 비교 설정은 주입기당 배선 1개 |
| I9 저널 사본 규칙 | 반영: keepJournals, 누락 목록, 미참조 사본 삭제 |
| I10 prepare 기록 방식·타임아웃 | 반영: 별도 행 형식 고정, `hookTimeoutSeconds` |
| I11 selfTestTarget 위치·self-test 스택 | 반영: 주입기별 키, DB만, 종류당 90초 |
| I12 반복 집계가 기준선 대비 거짓 신규 red | 반영: 별도 저장소(D-23)로 원천 차단 |
| I13 Pumba 보조 컨테이너 누수 탐지 | 반영: 스윕 순서, verify-no-leaks에 ancestor 검사 |
| I14 Pumba 대상 지정·비동기 주입 | 반영: 이름 해석, inject가 active 관측 후 반환 |
| I15 6.6 영향 코드·직렬화 diff | 반영: 영향 코드 목록, `@JsonInclude(NON_NULL)` |
| I16 계획 셀 단위 테스트·교차 실행 AT | 반영: AT-4a(PR 게이트), 교차 실행은 참고 데이터로 명시, validateChaosConfig step |
| I17 JDK 이미지 다이제스트·체크섬 이중 관리 | 반영: 다이제스트 고정, `ToolsLockTest` |

## 개정 1 리뷰 처리(2026-11-30)

리뷰어: Claude Fable(design-doc-reviewer, 19건), GPT 슬롯 — kiro 크레딧 소진·gpt-oss 503으로 체인 실패 → Claude Sonnet 대체(11건), Gemini 슬롯 — Argon·Flash 10분 타임아웃, glm-5 크레딧 소진으로 체인 실패(Flash 부분 응답 3건 확인, 기존 지적과 겹침 + 신규 2건) → 개정본에 Claude 재리뷰로 보완.

| 지적 | 처리 |
|---|---|
| F-I1/S-I8/G-I1 서비스 변수 주입기가 로드 단계에서 거부되고 infra self-test와 맞지 않음 | 반영: `selfTest` 필드, REQ-020 개정, `ServiceInjectorSelfTest`(6.10, D-18) |
| F-I2 15초 프로브에서 DROP 흔들림이 안 보임 | 반영: attempts에 상태·시간 기록, flaky 정의에 상태 차이 포함, 판정 기준은 유지하고 한계 명시(D-15) |
| F-I3 S2가 40초 경계 | 반영: S2 반복, boundary 표식 |
| F-I4 verify가 도구 자기 보고 | 반영: verifyMode 등급, cm4sb assault 내용 비교, chaosblade-net 독립 조회 |
| F-I5 ci-public 무변경 주장 모순 | 반영: "runs 그대로, docker-pause 필수 필드만 추가"로 정정, CTK 실행 조건 |
| F-I6/S-I1/G-I2 injectionPoint 하드코딩 | 반영: `injectionPoint`·`unit` 필수 필드 |
| F-I7 repeat 병합·집계·abort·verifier | 반영: 시나리오별 repeat 맵, 집계 규칙 4항, 저널 행 수 불변식 |
| F-I8 cleanup 변수 범위·이미지 해석 주체·경로 기준 | 반영: 의존성별 cleanup, `serviceImageVariant`, 루트 기준 경로 |
| F-I9 주입 소요에 준비 비용 혼입·이미지 pull 타임아웃 | 반영: `prepare` 훅, `fetchTools` 사전 pull, 표 3 주석 |
| F-I10/S-I9 CTK 스택 구성·잔존 확인·대조 셀 차이 | 반영: 6.8 재작성 |
| F-I11/S-I4 amd64 미검증 | 반영: 6.11 smoke 첫 태스크(D-22) |
| F-I12/S-I2/S-I3 Pumba 보조 컨테이너 누수, Ryuk 밖 컨테이너 | 반영: 스윕·shutdown hook(D-20) |
| F-I13 변형 이미지 라벨 상속 불가 | 반영: ImageBuilder가 라벨 재부착, stale 사유 1개 추가로 정정 |
| F-I14 NS 49%·S5 공백·S4 의미 차이 | 반영: 예상 NS 표, D-16, usage-notes 필수 항목(BLACKHOLE 실패 단계, 커넥션 점유) |
| F-I15 저널 입력·private 행·CI 산출물·루트 self-test 예산 | 반영: runId 기준 저널+사본, D-21, 아티팩트 전용, 새 주입기는 service self-test라 tainted infra self-test에 편입되지 않음 |
| F-I16 6종/7종 혼용·enum 이름 | 반영: 이름 목록 정의, enum 이름 사용, toxiproxy 지원 전부 |
| F-I17 S7 세부 | 반영: 타임아웃 15초, HTTP 증거 검사 포함, 예외 종류를 unit에 |
| F-I18 버전 근거 | 반영: `scripts/tools.lock`에 태그+다이제스트 고정. 근거: spike 때 `gaiaadm/pumba:latest`가 `--version` 1.6.0(2026-11-05)을 출력함 |
| F-I19 D-1 범위 서술·SPI 재검토 절 없음 | 반영: 6.1 범위 서술 정정, 6.0 신설 |
| S-I5 AT-2 위치 | 반영: AT-2a(PR)/AT-2b(비교 job) |
| S-I6 변형 이미지 baseline·agent 잔존 | 반영: S0(D-17), cbjvm agent 수명 명시 |
| S-I7 n=1 해석 | 반영: 반목표·selection-guide 규칙 |
| S-I10 사이드카 수명 | 반영: prepare에서 생성, 스택 수명 유지 |
| S-I11 동일 규칙 각주·인터페이스 이름 | 반영: 자동 각주, 기본 경로 인터페이스 탐지 |
| G 신규: cbjvm 멀티아키 체크섬 | 반영: TARGETARCH 분기 + `sha256sum -c` |
| G 신규: cm4sb env 누락 | 반영: 6.3 예시에 전체 env |

## 구현 중 결정과 발견(2026-11-30 ~ 12-01)

세부 Ruling 은 구현 ledger 에 있고, 여기에는 비교 결과의 해석에 영향을 주는 것만 남긴다.

| ID | 선택·발견 | 근거 | 틀렸을 때 비용 |
|---|---|---|---|
| D-25 | 어댑터는 ChaosBlade 실험을 "같은 플래그로 destroy" 대신 기록한 UID 로 destroy | 원복 명령에 장애 파라미터가 필요 없고, 실험 상태 파일을 사이드카·컨테이너 안에 둬 실행끼리 섞이지 않는다 | UID 파일이 사라지면 실험이 남는다 — 원복 확인(status)이 잡아 INVALID 로 드러난다 |
| D-26 | 서비스 self-test 는 주입기당 스택 1개, DB direct 배선, 종류당 150초 | 스택 기동(최대 3분)을 종류마다 반복하지 않는다. 비교 job 시간 예산(180분) 안에 든다 | 종류 사이 상태 오염을 놓칠 수 있음 — 종류마다 원복 확인·baseline 복귀를 확인해 줄였다 |
| D-27 | Docker 가 "no such object"를 소문자로 내는 버전을 지원 | 이 호스트의 Docker 가 소문자를 냈고, 어댑터가 컨테이너 부재를 오류로 처리해 ChaosBlade 사이드카 준비가 실패했다 | — (회귀 테스트로 고정) |
| D-28 | CTK 결과는 `status`와 `deviated`를 합쳐 기록, 프록시 비활성 액션 뒤 3초 대기 | CTK 저널은 가설이 깨져도 `status: completed`. Toxiproxy 프록시 비활성 직후 열린 풀 커넥션이 요청 1건을 더 처리해 가설이 통과했다(손 재현) | 대기 시간이 짧으면 다른 환경에서 다시 놓칠 수 있다 |
| D-29 | 다른 설정으로 `buildImages`를 돌리면 변형 이미지가 stale — 비교 전에는 비교 설정으로 빌드(README) | 기본 이미지는 jar 를 다시 빌드할 때마다 ID 가 바뀌고, 변형은 기본 이미지 ID 를 라벨로 기억한다. strict 게이트가 잡았다 | 비교 job 은 항상 비교 설정으로 빌드하므로 CI 영향 없음 |
| D-30 | S2(3000ms)의 PASS/RED 차이는 도구 비교 근거로 쓰지 않는다 | 네트워크 계층 도구들의 응답(39~42초)이 40초 판정 경계에 걸려 같은 앱 동작이 도구마다 다른 verdict 가 됐다. 경계 표식(⏱)과 선택 가이드에 명시 | 프로브 타임아웃은 기준선 비교 때문에 바꾸지 않았다(D-15) |

## 3단계 결정(2026-12-01)

자원 장애(R1 CPU 포화, R2 메모리 압박), 짧은 지연(S8), 비공개 대상의 앱 내부 도구 비교를 더하면서 내린 선택이다. 결과 수치는 비교 실행 `20261201-212202-0b44`(petclinic; pumba-stress 변경 뒤 재실행은 `20261202-004001-bdca`, D-39), `20261201-215924-6891`(community), `20261201-220532-fb86`(analytics)이다.

| ID | 선택 | 근거 | 대안과 기각 이유 | 틀렸을 때 비용 |
|---|---|---|---|---|
| D-31 | 장애 대상 열거형 `Dependency`에 `SERVICE`(서비스 컨테이너 자신)를 더하고, R1·R2를 주입기 SPI 시나리오로 둔다 | 주입기 SPI 시그니처(`supported`, `verifyClean`, `FaultSpec`)가 바뀌지 않아 2단계 장치(어댑터, 주입 확인, 저널, 반복 측정, 비교 저장소)를 그대로 쓴다. 이름 문제는 Javadoc을 "장애 대상(인프라 의존성 또는 서비스 자신)"으로 고쳐 다룬다 | 새 타입 `FaultTarget`으로 일반화 — 주입기·저널·self-test 시그니처가 모두 바뀌어 변경량이 3~4배. 1단계 INSTANCE 경로에 도구 분기 추가 — 반복 측정·비교 저장소를 다시 만들어야 하고 도구 추가가 코드 수정이 됨. 하니스 밖 스크립트 측정 — 판정식·누수 게이트·재현성이 없음 | `Dependency`라는 이름과 뜻이 어긋난다. 배선 코드(StackWiring, ChaosStack)에 SERVICE 예외 분기가 생겼다 |
| D-32 | 비공개 대상의 변형 이미지는 대상·도구마다 Dockerfile 4개(`docker/{community,analytics}-{cm4sb,cbjvm}/Dockerfile`)로 둔다 | 변형 설정에 build arg를 더하면 strict 이미지 게이트의 해시 규칙이 바뀐다. 파일 4개 복제가 더 적은 변경이다. 각 파일은 `ToolsLockTest`가 고정값과 대조한다 | build arg로 하나의 Dockerfile을 일반화 — 이미지 게이트 규칙 변경 | 대상이 늘면 파일이 대상 수 × 2로 는다. 그때 build arg 일반화를 다시 검토한다 |
| D-33 | 자원 장애의 주입 확인·원복 확인은 도구 응답이 아니라 `docker stats`(`observe-load.sh`)로 한다. 메모리 임계값은 무부하 사용량 U0 기준 증가분(MB)이다 | 도구 4종을 같은 기준(independent)으로 확인한다. ChaosBlade `blade create`와 stress-ng는 부하 프로세스가 OOM-kill돼도 성공처럼 보였다(usage-notes). JVM 평시 점유가 이미 높아 절대 %로 두면 무동작 도구도 active, 원복 뒤에도 active가 된다 | 도구 자기 보고(`blade status`, PID 존재) — 부하 소실을 못 잡음. 절대 % 임계값 — 위 오판 | `docker stats`는 컨테이너 cgroup 합계라 대상 안의 다른 프로세스 변화가 섞인다. 판정 직후 관측 부하를 증거에 남겨 드러낸다 |
| D-34 | R2 시도 중 서비스 컨테이너가 죽으면 그 시도는 RED다(INVALID 아님). 사망 검사가 부하 소실·응답 판정보다 우선한다 | 메모리 압박으로 서비스가 죽는 것은 측정하려는 결과 자체다. 원인(도구가 한도를 넘김, JVM 할당 증가)은 사용 특이 사항이 설명한다 | INVALID 처리 — 서비스 사망이라는 결과가 매트릭스에서 사라짐 | 도구 설정 오류(점유량 과다)로 죽은 시도도 RED로 보인다. 점유량을 여유의 0.6으로 제한해(D-37) 줄였다. 이번 실행에서 R2 사망은 0회였다 |
| D-35 | R1 워커 수는 모든 도구에서 4개로 고정한다 | 도구마다 워커 수가 다르면 응답 차이가 도구 특성인지 강도 차이인지 나눌 수 없다. spike에서 `--cpus 1` 하 응답은 무부하 19~27ms, 워커 2개 81~166ms, 4개 172~360ms, 8개 287~681ms였다. 4개는 무부하의 7~18배다 | 도구 기본값 — 강도 불일치. 워커 8개 — 응답이 길어지지만 판정 경계(1,000ms) 근처로 다가감 | 실측(`20261201-212202-0b44`)에서 4종 모두 CPU 98~100%, 응답 22~160ms로 spike(172~360ms)보다 짧았다. 1,000ms 이상 기준(idealMet)으로는 도구 차이가 드러나지 않았다 |
| D-36 | 자원 시나리오(SERVICE 단위)는 전용 스택을 쓰고 끝나면 버린다 | 메모리 제한 원복 값이 "제한 없음"이 아니라 2GiB다(Docker API에서 `memory=0`은 "변경 없음"). 같은 스택을 쓰면 이 값이 DB 시나리오 셀로 샌다 | 스택 공유 — 원복 값 누출 | 스택 기동 시간이 단위마다 든다(주입기 4개 × 1회) |
| D-37 | R2는 메모리 1024MiB 제한, 점유량 = 여유(1024 − U0)의 0.6, 여유가 256MiB 미만이면 INVALID, 판정 직후 부하가 사라졌으면 INVALID | spike에서 768MB 제한은 여유가 277MB뿐이라 stress-ng 400MB는 부하 프로세스만 OOM-kill, 쉘 300MB는 컨테이너 사망이었다. 남은 0.4를 판정 중 JVM 할당 증가의 여유로 둔다(Pumba 확인 때 판정 40회에 +24MiB). 부하 없는 응답이 PASS로 남지 않게 부하 소실을 INVALID로 둔다 | 고정 바이트 점유 — 대상마다 U0가 달라 사망·무효가 갈림. 부하 소실 PASS — 장애 없는 측정이 결과로 남음 | 실측에서 3종 모두 822~829/1024MB에서 응답 17~23ms(3회 PASS)였다. 1GiB 안에서 JVM이 이 점유를 견딘다는 결과이고, 한도에 더 가까운 압박의 동작은 재지 않았다 |
| D-38 | 비공개 대상 비교 설정은 대상마다 하나(`config/compare-community.yaml`, `config/compare-analytics.yaml`) | 주입기 항목의 `toolVersion`·`unit`은 하나뿐이다. 한 파일에 두 대상을 넣으면 CM4SB 2.7.2/3.2.2와 JDBC 클래스(ClientPreparedStatement/PgPreparedStatement) 차이가 한 값으로 뭉친다. 매트릭스 표 1은 (설정, 주입기)마다 한 행이다 | 한 파일 — 버전·unit 표기 오류 | 설정 파일이 대상 수만큼 늘고, `serviceSelfTest`·`compareReport`를 설정마다 따로 돌린다(README 로컬 전용 실행) |
| D-39 | `pumba-stress`는 `pumba stress --inject-cgroup`으로 stress-ng를 대상 컨테이너 cgroup 안에서 돌린다(기본 모드인 cgroup 부모 방식을 쓰지 않는다) | CI run 46677508304(GitHub 러너, cgroup v2·systemd 드라이버)에서 기본 모드의 부하가 대상 `docker stats`에 잡히지 않아 R1·R2 self-test가 주입 확인 INACTIVE였다. 같은 cgroup에 넣으면 자원 회계를 공유하므로 드라이버와 무관하게 합산된다. 로컬(cgroupfs 드라이버)에서 CPU 99~101%, `--vm-bytes 320M`에서 322MiB 합산과 라벨·조기 종료 동작이 그대로임을 확인했다 | 기본 모드 유지 + CI에서 N/S — 로컬에서만 측정되는 도구가 되어 비교에서 빠진다. systemd 드라이버에서 cgroup 부모 경로를 맞추는 우회 — Pumba 내부 동작에 기대는 설정이 된다 | `/cg-inject`가 없는 stress 이미지로 바꾸면 주입이 실패한다(`pumba.stressImage` 고정으로 막는다). 대상 cgroup에 부하 프로세스가 들어가므로 R2 점유가 대상 메모리 한도에 직접 걸린다 — 이는 다른 3종과 같은 조건이다 |

## 3단계 확인 기록: Pumba stress (2026-12-01)

설계 §5.6의 확인 항목. 로컬은 macOS arm64 Docker Desktop(cgroup v2), Pumba 1.6.0, petclinic 서비스에 `--cpus 1 --memory 1024m`을 건 상태다. CI 열은 GitHub Actions `ubuntu-latest`(amd64) PR 라벨 실행 결과다.

| 항목 | 로컬 | CI | 결정 |
|---|---|---|---|
| 1. cgroup v2에서 동작 | 동작함. `pumba stress --stressors "--cpu 4 --cpu-load 100"`에서 서비스 CPU 99.4%, 응답 129~175ms | 동작함(`--inject-cgroup`). ubuntu-latest amd64 러너, self-test CPU·MEM PASSED, R1 3/3 PASS(CPU 100%, 응답 272~373ms) | 지원으로 설정 |
| 2. `docker stats <대상>`에 부하 합산 | 합산됨. CPU 99.4%, 메모리 `--vm-bytes 320M`에서 488 → 810MiB | 기본 모드는 합산 안 됨(run 46677508304, systemd 드라이버). `--inject-cgroup`에서 합산됨: CPU 100%, R2 메모리 772/1024MB | `observe-load.sh`로 그대로 관측 |
| 3. 보조 컨테이너 라벨 | `test-run` 라벨은 붙일 수 없음. Pumba가 `com.gaiaadm.pumba.kind=stress`, `com.gaiaadm.pumba.target=<대상 컨테이너 ID>`를 붙인다 | 같음. self-test·비교 실행 뒤 `--stress-image` 누수 검사 0 | REQ-153 구현: `HelperSweeper`와 누수 검사가 `com.gaiaadm.pumba.kind=stress` + 대상 ID로 찾는다 |
| 4. 조기 종료 | `docker stop -t 20 <pumba>`(SIGTERM)로 보조 컨테이너까지 제거됨, CPU 0.6%로 복귀 | 같음. 원복 확인 PASS, self-test 뒤 누수 0 | 2단계 pumba.sh와 같은 stop → rm 순서 |
| 5. `--stress-image` 요구 | 기본 `ghcr.io/alexei-led/stress-ng:latest`(`/cg-inject` 포함, 다중 아키텍처 다이제스트 `sha256:6f5de542…`). cgroup 부모 방식은 `--inject-cgroup` 없이 동작 | 같은 다이제스트의 amd64 매니페스트로 동작, `/cg-inject` 사용 | `pumba.stressImage`에 이 다이제스트를 고정. `stressng.image`(바이너리 추출용 `alexeiled/stress-ng`, `sha256:91f1313a…`)와 별개 키. CI 결과로 `--inject-cgroup`을 쓰도록 바꿨다(아래, D-39) |

CI 결과(2026-12-02): PR #5의 CI run 46677508304(`run-compare` job, `serviceSelfTest` 단계)에서 pumba-stress의 CPU_SATURATE·MEM_PRESSURE가 둘 다 주입 확인(verifyActive)에서 INACTIVE로 실패했다. 주입은 성공했으므로 보조 컨테이너는 떴지만, 기본 모드(`--cgroup-parent`로 대상 아래 자식 cgroup)의 부하가 GitHub 러너(cgroup v2, systemd 드라이버)에서는 대상의 `docker stats`에 합산되지 않았다. 로컬 Docker Desktop(cgroupfs 드라이버)에서는 합산됐으므로 2번 항목의 결과가 환경에 따라 갈렸다. 어댑터는 이제 `--inject-cgroup`을 붙여 stress-ng를 대상 컨테이너 cgroup 안에서 돌린다(자원 회계 공유). 로컬에서 대상 CPU 99~101%, `--vm-bytes 320M`에서 322MiB가 합산됐고, 보조 컨테이너 라벨과 `docker stop -t 20` 뒤 보조 컨테이너 0개는 그대로였다. 로컬 self-test 8조합과 petclinic 비교 재실행도 이 방식으로 돌렸다. 위 표의 CI 열은 재실행 라벨 run(https://github.com/baekchangjoon/spring-chaos-harness/actions/runs/46692144558, `run-compare` job green: serviceSelfTest 18건 PASSED, 비교 실행 `compareReport` 성공, 누수 0)의 결과다(D-39).

같은 spike에서 R2 여유도 확인했다. 1024MiB 제한에서 U0는 488MiB였다. 판정 프로브 10회 뒤 RSS는 +12MiB, 40회 뒤 +24MiB 늘었다. cleanMb 여유(0.3 × bytes ≈ 96MiB)보다 작으므로 계수는 그대로 둔다.

## 3단계 확인 기록: ChaosBlade mem-percent (2026-12-01)

Task 9 self-test에서 chaosblade-res MEM_PRESSURE(`blade create mem load --mode ram --mem-percent 85`)가 서비스 컨테이너는 살려 둔 채 stressor만 OOM-kill돼 부하가 관측되지 않았다. `--mem-percent`의 기준을 확인했다. ChaosBlade 1.8.2, `eclipse-temurin:21-jre` 컨테이너(`--memory 1024m`), 호스트 MemTotal 32GB(32,810,996kB), 측정 시 호스트 사용 약 1.35GB(MemTotal − MemAvailable).

| `--mem-percent` | 컨테이너 메모리 증가 | 비고 |
|---|---|---|
| 1 | 약 0MiB | 호스트 사용률이 이미 1%를 넘는다 |
| 2 | 약 0MiB | 같다 |
| 5 | 약 +700MiB | |
| 6 | 약 +955MiB | 1024MiB 한도 근처, OOM 직전 |

결론: `--mem-percent`는 "P% 할당"이 아니라 호스트 MemTotal 기준의 사용률 목표다. 1.8.2에는 절대 바이트나 cgroup 한도 기준 모드가 없다. blade가 목표 사용률과 현재 사용량에서 채울 양을 정확히 어떤 식으로 계산하는지는 확인하지 못했다. 위 측정값은 단순식 "MemTotal × P% − 호스트 사용량"(5%면 약 +290MiB)으로 재현되지 않는다. 확인된 것은 결과가 호스트 사용량에 따라 0부터 한도 초과까지 달라지고 1% 단위로만 조절된다는 점이다. 1% 단위가 호스트 RAM의 1%(이 호스트에서 약 320MiB)여서 R2의 바이트 목표(약 320MiB)와 크기가 같으므로, 1024MiB 제한 안에서 목표를 맞출 수 없다.

검토한 대안: inject 시점에 `/proc/meminfo`에서 P를 계산하는 어댑터는 채택하지 않았다. 1% 단위가 목표와 거의 같은 크기라 목표에 맞출 해상도가 없고, 결과가 실행 중에도 변하는 호스트 사용량에 달려 있어 반복 측정마다 점유량이 달라진다. 그래서 chaosblade-res는 MEM_PRESSURE를 `unsupported`(N/S)로 선언한다(도구 한계, INVALID 셀이 아니다). CPU_SATURATE(R1)는 지원한다. 설계 rev 3.3 §10.4, 요구사항 rev 2.2.
