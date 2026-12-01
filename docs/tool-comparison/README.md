# 단독 호스트 장애주입 도구 비교

AWS·쿠버네티스에 묶이지 않고 단독 호스트·쉘에서 쓸 수 있는 장애주입 도구를, 같은 대상·같은 시나리오·같은 판정식으로 실제로 돌린 결과입니다. 목적은 "도구 하나로 모든 장애를 만들 수 없다"는 전제에서 목적과 상황에 맞는 도구를 고를 근거를 남기는 것입니다.

비교 범위는 두 가지입니다.

- 의존성 경로 장애: 서비스와 DB·Redis 사이의 연결 거부, 블랙홀, 지연, 커넥션 풀 고갈, 호출 예외. 대상은 spring-petclinic(공개)과 비공개 서비스 3개(community, analytics, auth-user)입니다.
- 서비스 컨테이너 자원 장애: CPU 포화(R1), 메모리 압박(R2). 대상은 spring-petclinic입니다.

## 읽는 순서

1. [selection-guide.md](selection-guide.md) — 상황별로 어떤 도구를 쓸지, 근거 셀과 함께.
2. [matrix.md](matrix.md) — 실측 매트릭스(생성물). 표 1 주입기 개요, 표 2 시나리오별 판정, 표 3 주입·원복 소요, 표 4 Chaos Toolkit 대조.
3. [usage-notes.md](usage-notes.md) — 도구별 설치·권한·원복 방식·조용한 실패 등 사용 특이 사항.
4. [decisions.md](decisions.md) — 비교 설계에서 내린 선택과 근거.
5. [spike-2026-11-30.md](spike-2026-11-30.md), [spike-2026-12-01.md](spike-2026-12-01.md) — 사전 검증 관측 기록.

## 비교 대상

의존성 경로 장애:

| 주입기 | 도구 | 장애를 거는 곳 |
|---|---|---|
| `toxiproxy` | Toxiproxy 2.11 | 서비스와 DB 사이 프록시 |
| `netem` | tc + iptables(netshoot 컨테이너) | DB 컨테이너 네트워크 네임스페이스 |
| `pumba` | Pumba 1.6.0 | DB 컨테이너 네트워크 네임스페이스(netem) |
| `chaosblade-net` | ChaosBlade 1.8.2 network | DB 네트워크 네임스페이스를 공유하는 사이드카 |
| `chaosblade-jvm` | ChaosBlade 1.8.2 JVM | 서비스 JVM(JDBC 메서드) |
| `cm4sb` | Chaos Monkey for Spring Boot 4.0.0 / 3.2.2 / 2.7.2 | 서비스 JVM(Spring Repository 메서드) |
| `docker-pause` | docker CLI | DB 컨테이너 전체 정지 |
| (실험기) | Chaos Toolkit 1.21.4 | 위 도구를 HTTP 로 호출하는 실험 정의·실행 |

서비스 컨테이너 자원 장애:

| 주입기 | 도구 | 장애를 거는 곳 |
|---|---|---|
| `shell-stress` | sh(`docker exec`) | 서비스 컨테이너 안 쉘 프로세스(기준 도구) |
| `chaosblade-res` | ChaosBlade 1.8.2 cpu/mem | 서비스 컨테이너 안 ChaosBlade 실험 |
| `stress-ng` | stress-ng(정적 바이너리) | 서비스 컨테이너 안 stress-ng 프로세스 |
| `pumba-stress` | Pumba 1.6.0 stress | 서비스 컨테이너 cgroup 을 부모로 하는 stress-ng 보조 컨테이너 |

## 다시 돌리기(petclinic, CI 와 같은 실행)

```bash
./gradlew fetchTools buildImages -Pchaos.config=config/compare-petclinic.yaml -Pchaos.strictImages=true
./gradlew serviceSelfTest -Pchaos.config=config/compare-petclinic.yaml -Pchaos.strictImages=true
./gradlew compareReport -Pchaos.config=config/compare-petclinic.yaml -Pchaos.strictImages=true
scripts/verify-no-leaks.sh --all-labels --tc-image --stress-image
```

`compareReport`가 `docs/reports/compare-cells.json`, `docs/reports/ctk-results.json`, `docs/tool-comparison/matrix.md`를 갱신합니다. gap 리포트와 기준선은 바뀌지 않습니다. CI 에서는 `.github/workflows/compare.yml`(수동, 주 1회, PR 라벨 `run-compare`)이 같은 일을 하고 결과를 아티팩트로 올립니다.

`--stress-image`는 Pumba stress 보조 컨테이너를 호스트 전체에서 찾습니다. 같은 호스트에서 다른 Pumba stress 실험을 돌리는 중이면 이 옵션을 빼고 실행합니다.

## 로컬 전용 실행(비공개 대상)

community, analytics, auth-user 는 비공개 저장소라 CI 에서 체크아웃할 수 없습니다. 이 세 설정은 로컬에서만 돌립니다. 대상 소스를 이 저장소와 같은 부모 디렉터리에 둡니다(`../tainted-spring-community`, `../tainted-spring-analytics`, `../tainted-spring-auth-user`).

community(MySQL, Boot 2.7):

```bash
./gradlew fetchTools buildImages -Pchaos.config=config/compare-community.yaml -Pchaos.strictImages=true
./gradlew serviceSelfTest -Pchaos.config=config/compare-community.yaml -Pchaos.strictImages=true
./gradlew compareReport -Pchaos.config=config/compare-community.yaml -Pchaos.strictImages=true
scripts/verify-no-leaks.sh --all-labels --tc-image --stress-image
```

analytics(PostgreSQL, Boot 3.4):

```bash
./gradlew fetchTools buildImages -Pchaos.config=config/compare-analytics.yaml -Pchaos.strictImages=true
./gradlew serviceSelfTest -Pchaos.config=config/compare-analytics.yaml -Pchaos.strictImages=true
./gradlew compareReport -Pchaos.config=config/compare-analytics.yaml -Pchaos.strictImages=true
scripts/verify-no-leaks.sh --all-labels --tc-image --stress-image
```

auth-user(MySQL + Redis, 네트워크 계층 도구 교차 확인):

```bash
./gradlew fetchTools buildImages -Pchaos.config=config/compare-authuser-local.yaml -Pchaos.strictImages=true
./gradlew serviceSelfTest -Pchaos.config=config/compare-authuser-local.yaml -Pchaos.strictImages=true
./gradlew compareReport -Pchaos.config=config/compare-authuser-local.yaml -Pchaos.strictImages=true
scripts/verify-no-leaks.sh --all-labels --tc-image --stress-image
```

- `serviceSelfTest`는 설정의 서비스 self-test 주입기(community·analytics 는 `cm4sb`, `chaosblade-jvm`)를 그 대상에서 확인하고, 자원 러너 self-test(무동작·실패·종료 가짜 주입기)도 함께 돌립니다. 자원 주입기 self-test는 이 설정들에 자원 주입기가 없어 건너뜁니다(SKIPPED 1건).
- 자원 러너 self-test는 설정과 관계없이 petclinic 이미지(`chaos-petclinic:local`)로 스택을 띄웁니다. 처음이면 위 petclinic 절의 `buildImages`를 먼저 한 번 돌립니다.
- 각 실행은 같은 비교 저장소(`docs/reports/compare-cells.json`)에 셀을 더합니다. 셀 키에 대상 이름이 들어가므로 다른 대상의 셀을 지우지 않고, 같은 키의 셀만 새 결과로 바뀝니다.

### 갱신 절차

1. 위 명령을 바꾸려는 대상만 돌립니다. 셋 다 돌릴 필요는 없습니다.
2. `compareReport` 출력에서 `verifyReport: OK`를 확인하고, `scripts/verify-no-leaks.sh` 출력이 `누수 0`인지 확인합니다.
3. 바뀐 `docs/reports/compare-cells.json`, `docs/reports/compare-journals/`, `docs/tool-comparison/matrix.md`를 함께 커밋합니다. 셀이 참조하지 않는 저널 사본은 `renderComparison`이 지우므로 삭제된 파일도 커밋에 넣습니다.
4. 판정이 바뀐 셀이 [selection-guide.md](selection-guide.md)나 [usage-notes.md](usage-notes.md)에 인용돼 있으면 두 문서의 해당 문장과 수치를 고칩니다. 인용한 셀 키가 저장소에 없으면 `./gradlew test`의 문서 검사가 실패합니다.
5. 변형 이미지(`-cm4sb`, `-cbjvm`)는 기본 이미지 ID 를 라벨로 기억합니다. 같은 대상을 포함한 다른 설정(예: 루트 설정)으로 `buildImages`를 돌려 기본 이미지가 다시 만들어졌다면, 변형 이미지가 오래된 것으로 판정되므로 비교 전에 그 비교 설정으로 `buildImages`를 다시 돌립니다.

## 범위 밖

- 프로세스 종료·디스크·파일 디스크립터 장애는 비교하지 않았습니다.
- 자원 장애(R1·R2)는 petclinic 에만 걸었습니다. 비공개 대상에는 앱 내부 도구 비교(S0·S2·S4·S7·S8)만 돌렸습니다.
- 모든 수치는 macOS arm64 Docker Desktop 한 호스트의 측정값입니다. CI(amd64) 결과는 PR 라벨 실행으로 따로 확인합니다.
