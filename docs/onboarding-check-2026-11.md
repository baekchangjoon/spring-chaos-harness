# 외부인 quickstart 검증 기록 (2026-11-30)

REQ-057 검증 기록입니다. 이 프로젝트 맥락이 없는 에이전트가 빈 디렉터리에서 README의 "빠른 시작"만 보고 수행했습니다.

## 조건
- 브랜치: `feat/config-injector-spi`(병합 전이라 README의 clone 명령에 `-b feat/config-injector-spi`만 추가)
- 환경: macOS, Docker Desktop 실행 중, 셸의 `JAVA_HOME`은 JDK 11(바꾸지 않음), JDK 21 설치됨

## 결과
| 단계 | 명령 | 결과 |
|---|---|---|
| clone | 하니스(브랜치 지정)와 `baekchangjoon/spring-petclinic` | 성공 |
| 1 | `./gradlew buildImages -Pchaos.config=config/ci-public.yaml` | 성공(11초). `OK  petclinic — chaos-petclinic:local @ b6f9393`. 셸이 JDK 11이어도 jar 빌드 성공 |
| 2 | `./gradlew test -Pchaos.config=config/ci-public.yaml` | 성공(3분 49초). `verifyGateCoverage: OK` |
| 3 | `./gradlew chaosReport verifyReport -Pchaos.config=config/ci-public.yaml` | 성공(4분 13초). `verifyReport: OK (20261130-154723-9860)` |
| 추가 | `scripts/verify-no-leaks.sh` | `누수 0` |

**완주**: 게이트 green이고, 리포트가 이번 실행 ID로 다시 생성되어 petclinic 17셀(pass 6 / red 7 / N/S 4)이 들어 있습니다.

## 발견한 README 문제와 반영
| 발견 | 반영 |
|---|---|
| 빠른 시작이 커밋된 6대상 리포트를 덮어쓴다는 안내가 없음 | 경고와 `git checkout -- docs/` 안내 추가 |
| 리포트가 원래 커밋돼 있어 "파일이 있다"로는 완료를 판단할 수 없음 | `마지막 실행:` 줄과 실행 ID 대조를 완료 기준으로 명시 |
| 소요 시간 안내 없음 | 2·3단계 약 4분, 첫 실행은 더 걸림을 명시 |
| 빠른 시작 안에 "red는 실패가 아님"과 기대 결과가 없음 | petclinic의 기대 red(S1·S1b·S3·S4·S6) 명시 |
| 설정 예시가 실제 공개 설정과 다름 | 예시가 축약본임을 명시 |
| 주입기 표에 없는 `jdbc-side`·`docker-api`가 리포트에 나옴 | 결과 읽기 절에 설명 추가 |
| 누수 확인이 빠른 시작에 없음 | 4단계로 추가 |
| `숨긴 셀`, S2 39초 pass, 30000ms, 항상 붙는 메모의 의미가 설명되지 않음 | 결과 읽기 절에 설명 추가 |
| 병합 전에는 README의 clone 명령이 옛 main을 받음 | 병합 후 해소되므로 README는 그대로 둠 |

## 반영하지 않은 관찰
- Gradle 첫 줄의 `Invalid Java installation found …` 경고: 이 머신의 툴체인 탐지 경고로, 실행에는 영향이 없음.
- 이미지 라벨에 베이스 이미지(ubuntu)의 `org.opencontainers.image.*` 라벨이 섞여 보임: 하니스가 붙이는 출처 라벨(`org.opencontainers.image.revision`, `chaos.*`)은 그대로 정확함. 후속 개선 후보.
- 게이트 출력에서 정상상태 확인 줄(`REQ-001`)을 찾기 어려움: 후속 개선 후보.
