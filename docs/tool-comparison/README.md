# 단독 호스트 장애주입 도구 비교

AWS·쿠버네티스에 묶이지 않고 단독 호스트·쉘에서 쓸 수 있는 장애주입 도구를, 같은 대상(spring-petclinic + MySQL)·같은 시나리오·같은 판정식으로 실제로 돌린 결과입니다. 목적은 "도구 하나로 모든 장애를 만들 수 없다"는 전제에서 목적과 상황에 맞는 도구를 고를 근거를 남기는 것입니다.

## 읽는 순서

1. [selection-guide.md](selection-guide.md) — 상황별로 어떤 도구를 쓸지, 근거 셀과 함께.
2. [matrix.md](matrix.md) — 실측 매트릭스(생성물). 표 1 주입기 개요, 표 2 시나리오별 판정, 표 3 주입·원복 소요, 표 4 Chaos Toolkit 대조.
3. [usage-notes.md](usage-notes.md) — 도구별 설치·권한·원복 방식·조용한 실패 등 사용 특이 사항.
4. [decisions.md](decisions.md) — 비교 설계에서 내린 선택과 근거.
5. [spike-2026-11-30.md](spike-2026-11-30.md) — 사전 검증(arm64·amd64) 관측 기록.

## 비교 대상

| 주입기 | 도구 | 장애를 거는 곳 |
|---|---|---|
| `toxiproxy` | Toxiproxy 2.11 | 서비스와 DB 사이 프록시 |
| `netem` | tc + iptables(netshoot 컨테이너) | DB 컨테이너 네트워크 네임스페이스 |
| `pumba` | Pumba 1.6.0 | DB 컨테이너 네트워크 네임스페이스(netem) |
| `chaosblade-net` | ChaosBlade 1.8.2 network | DB 네트워크 네임스페이스를 공유하는 사이드카 |
| `chaosblade-jvm` | ChaosBlade 1.8.2 JVM | 서비스 JVM(JDBC 메서드) |
| `cm4sb` | Chaos Monkey for Spring Boot 4.0.0 | 서비스 JVM(Spring Repository 메서드) |
| `docker-pause` | docker CLI | DB 컨테이너 전체 정지 |
| (실험기) | Chaos Toolkit 1.21.4 | 위 도구를 HTTP 로 호출하는 실험 정의·실행 |

## 다시 돌리기

```bash
./gradlew fetchTools buildImages -Pchaos.config=config/compare-petclinic.yaml
./gradlew serviceSelfTest -Pchaos.config=config/compare-petclinic.yaml -Pchaos.strictImages=true
./gradlew compareReport -Pchaos.config=config/compare-petclinic.yaml -Pchaos.strictImages=true
```

`compareReport`가 `docs/reports/compare-cells.json`, `docs/reports/ctk-results.json`, `docs/tool-comparison/matrix.md`를 갱신합니다. gap 리포트와 기준선은 바뀌지 않습니다. CI 에서는 `.github/workflows/compare.yml`(수동, 주 1회, PR 라벨 `run-compare`)이 같은 일을 하고 결과를 아티팩트로 올립니다.

## 범위 밖

- CPU·메모리·프로세스 장애(ChaosBlade cpu/mem, stress-ng)는 다음 단계로 미뤘습니다(결정 D-9). 이 비교는 의존성(DB) 경로 장애만 다룹니다.
- 앱 내부 도구(CM4SB, ChaosBlade JVM)는 petclinic 에만 적용했습니다(결정 D-6).
