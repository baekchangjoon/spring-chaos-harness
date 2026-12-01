# 도구별 사용 특이 사항

> 근거: [spike 기록](spike-2026-11-30.md)(arm64 Docker Desktop, amd64 GitHub Actions), 서비스 스택 self-test(`./gradlew serviceSelfTest`),
> 비교 실행 저널(`docs/reports/compare-journals/`). 실측 지표는 2026-12-01 비교 실행 `20261201-085553-4f95`(arm64 Docker Desktop) 값이고 단위는 ms,
> `최소/중앙값/최대`입니다. command 주입기 수치에는 어댑터 오버헤드(일회성 `docker run` 등)가 포함됩니다 — 도구 자체의 반응 속도로 읽지 않습니다.
> 모든 도구에 같은 항목을 둡니다: 설치·권한, 아키텍처, 원복 방식·책임 주체, 조용한 실패, BLACKHOLE 실패 단계, 지연 중 커넥션 점유, 실측 지표.

## Toxiproxy (`toxiproxy`)

### 설치·권한
- 스택이 Toxiproxy 컨테이너를 띄우고 서비스가 프록시를 거치도록 배선을 바꿔야 합니다(proxied). 추가 권한은 없습니다.
- 운영과 다른 경로(프록시 홉)가 생깁니다. 직결 경로에서는 쓸 수 없습니다(설정 검증이 막음).

### 아키텍처
- 공식 이미지가 멀티 아키텍처입니다. arm64·amd64 모두 문제 없었습니다.

### 원복 방식·책임 주체
- 하니스가 toxic 을 지우고 프록시를 다시 켭니다. Toxiproxy API 상태(toxic 목록, enabled)로 독립 확인합니다.

### 조용한 실패
- 주입 확인은 API 로 합니다. 다만 **프록시를 끈(`enabled:false`) 직후에는 이미 열린 풀 커넥션이 요청 1건을 더 처리할 수 있습니다** — 손으로 재현했을 때 끈 직후 요청은 0.02초에 200, 3초 뒤 요청은 무응답이었습니다. 장애 직후 바로 한 번만 찔러 보는 실험(예: Chaos Toolkit 가설)은 장애가 안 걸린 것으로 오판할 수 있어 몇 초 기다립니다.

### BLACKHOLE 실패 단계
- timeout toxic(0): 연결은 수립되고 데이터만 흐르지 않습니다.

### 지연 중 커넥션 점유
- 데이터 흐름(스트림)에 지연을 넣으므로 쿼리 중인 커넥션을 쥔 채 지연됩니다. 풀 고갈(S4)이 재현됐고 응답 수는 시도마다 흔들렸습니다(6~10/15).

### 실측 지표
- 주입 1/1/3, 원복 3/10/539, 주입 확인 ACTIVE 12/12.
- 연결 거부(S1)·리셋(S3)·블랙홀·지연·타임아웃·대역폭을 모두 지원하는 유일한 도구였습니다(CALL_ERROR 제외).

## tc + iptables (`netem`, netshoot 컨테이너)

### 설치·권한
- 대상(DB) 컨테이너의 네트워크 네임스페이스에 `--net container:<DB>` 로 들어간 일회성 netshoot 컨테이너에 `NET_ADMIN`이 필요합니다.
- 별도 데몬이 없어 가장 단순합니다. 대신 명령(tc qdisc, iptables 규칙)을 직접 다뤄야 합니다.

### 아키텍처
- arm64·amd64 모두 동작했습니다. amd64 GitHub 러너는 `sch_netem` 커널 모듈이 처음에 로드돼 있지 않았지만 tc 실행 시 자동으로 올라왔습니다(spike).

### 원복 방식·책임 주체
- 하니스(어댑터)가 qdisc 를 지우고 규칙을 모두 지웁니다(멱등). 원복 확인은 qdisc·iptables 직접 조회(독립 확인).

### 조용한 실패
- 관측하지 못했습니다. 다만 `REJECT --reject-with tcp-reset` 하나로 연결 거부(S1)와 리셋(S3)을 함께 만들기 때문에 두 장애를 구분하지 못합니다(매트릭스 † 표식).
- 지연은 인터페이스 전체 egress 에 걸리므로 그 DB 에 붙는 다른 연결도 함께 느려집니다.

### BLACKHOLE 실패 단계
- iptables DROP: 의존성 포트로 들어오는 패킷을 버립니다. 새 연결은 수립 단계에서, 기존 연결은 읽기 대기에서 막힙니다. spike 에서 같은 DROP 이 30초 500(새 연결 타임아웃)과 45초 무응답(기존 연결 읽기 대기)으로 갈렸습니다.

### 지연 중 커넥션 점유
- 패킷 지연이므로 쿼리 중인 커넥션을 쥔 채 지연됩니다. S4 는 RED 이고 응답 수가 흔들렸습니다(2~6/15).

### 실측 지표
- 주입 218/235/255, 원복 229/243/2613, 주입 확인 ACTIVE 12/12.
- S2(3000ms)에서 응답이 40초 판정 경계를 넘나들었습니다: 최종 실행은 3회 모두 무응답, 직전 실행은 39.1초 1회·무응답 2회.

## Pumba (`pumba`)

### 설치·권한
- Pumba 컨테이너에 docker.sock 을 마운트합니다 — 호스트 root 수준 권한입니다. 공유 러너에서는 쓰지 않습니다.
- Pumba 가 대상 netns 에 tc 보조 컨테이너(`pumba-alpine-nettools`)를 스스로 띄웠다가 지웁니다. 첫 실행은 이미지 내려받기 시간이 듭니다(`fetchTools`가 미리 받음).
- 대상을 컨테이너 ID 가 아니라 이름으로 찾습니다. 어댑터가 `docker inspect`로 이름을 구해 넘깁니다.

### 아키텍처
- arm64·amd64 이미지가 있습니다(1.6.0). 둘 다 동작했습니다.

### 원복 방식·책임 주체
- Pumba 프로세스가 `--duration` 만료나 SIGTERM(`docker stop`) 때 qdisc 를 지웁니다. 원복 책임이 도구 프로세스 수명에 묶입니다 — 프로세스가 비정상 종료하면 qdisc 가 남을 수 있습니다(추측, SIGKILL 은 실험하지 않음). 하니스는 qdisc 를 netshoot 로 직접 조회해 원복을 확인합니다.

### 조용한 실패
- 기본 지연에 지터(10ms·상관 20%)가 붙습니다. 다른 도구와 조건을 맞추려면 `--jitter 0`을 줘야 합니다(어댑터가 줌, self-test 가 qdisc 에서 지터 없음을 확인).
- `-d`로 띄우면 명령이 장애가 걸리기 전에 반환합니다. 어댑터가 qdisc 를 관측할 때까지 최대 20초 기다립니다.
- 기본 로그가 거의 없어 실패 원인 파악이 어렵습니다.

### BLACKHOLE 실패 단계
- netem `loss 100%`: 인터페이스 egress 전체 패킷 손실. 연결 거부(REJECT) 액션은 없습니다.

### 지연 중 커넥션 점유
- 패킷 지연이므로 커넥션을 쥔 채 지연됩니다. S4 RED, 응답 5~7/15.

### 실측 지표
- 주입 2098/2239/2307(장애 관측 대기 포함), 원복 1707/1737/1867(`docker stop` 포함), 주입 확인 ACTIVE 9/9.
- S2(3000ms)는 3회 모두 40초 판정 경계를 넘었습니다.

## ChaosBlade network (`chaosblade-net`)

### 설치·권한
- 공식 tarball(1.8.2, linux arm64/amd64)을 받아 DB netns 를 공유하는 사이드카(netshoot)에 넣어 실행합니다. `NET_ADMIN` 필요.
- 실험마다 UID 를 돌려주고 상태를 자기 디렉터리의 로컬 DB(`chaosblade.dat`)에 저장합니다. 실행끼리 섞이지 않도록 사이드카를 스택마다 따로 둡니다.

### 아키텍처
- 1.8.2 부터 arm64 tarball 과 `chaosblade-tool-arm64` 이미지가 있습니다. 둘 다 동작했습니다.

### 원복 방식·책임 주체
- 하니스가 기록한 UID 로 `blade destroy` 합니다. 원복 확인은 사이드카에서 qdisc·iptables 직접 조회(독립 확인).

### 조용한 실패
- 액션마다 포트 플래그 이름이 다릅니다: `network delay`는 `--local-port`, `network drop`은 `--destination-port`. 잘못 쓰면 `unknown flag` 오류라 조용하지는 않습니다.
- 연결 거부(reject) 액션이 없어 S1·S3·S5 를 만들 수 없습니다.

### BLACKHOLE 실패 단계
- `network drop --network-traffic in`: 의존성 포트로 들어오는 패킷을 버립니다(iptables DROP 과 같은 단계).

### 지연 중 커넥션 점유
- 패킷 지연(의존성 포트 출발 패킷만)이므로 커넥션을 쥔 채 지연됩니다. S4 RED, 응답 2~6/15.

### 실측 지표
- 준비(사이드카 생성 + blade 복사) 799, 주입 915/945/985, 원복 864/895/932, 주입 확인 ACTIVE 9/9.
- S2(3000ms)는 3회 모두 40초 판정 경계를 넘었습니다.

## ChaosBlade JVM (`chaosblade-jvm`)

### 설치·권한
- 서비스 컨테이너 안에서 `blade prepare jvm --pid 1`로 실행 중 JVM 에 에이전트를 붙입니다. **JRE 이미지에서는 attach 가 되지 않아**(jdk.attach 모듈 없음) JDK 런타임 변형 이미지(`-cbjvm`)를 만들었습니다. 앱 소스는 바꾸지 않았습니다.
- 런타임이 JRE → JDK 로 바뀌는 것이 비교 교란 요인입니다. 무장애 응답(S0)은 23ms 로 기본 이미지(24~30ms)와 차이가 없었습니다(`chaosblade-jvm|direct|DB|petclinic|S0`).

### 아키텍처
- arm64·amd64 모두 attach 와 메서드 지연이 동작했습니다(amd64 에서 prepare 약 17초, arm64 약 6초).

### 원복 방식·책임 주체
- 하니스가 UID 로 destroy 합니다. 에이전트는 스택이 끝날 때까지 JVM 에 남습니다.

### 조용한 실패
- **전용 `mysql delay` 플러그인이 mysql-connector-j 9.5 에서 success 를 돌려주고도 효과가 없었습니다**(spike). 일반 `jvm delay`로 `com.mysql.cj.jdbc.ClientPreparedStatement#executeQuery`를 직접 지정해야 했습니다. "도구가 성공을 돌려줌 = 주입됨"이 아닙니다.
- 주입 확인은 `blade status`(도구 자기 보고)뿐입니다. 독립 확인 수단이 없어 매트릭스에 ⓢ 로 표시합니다.

### BLACKHOLE 실패 단계
- 해당 없음 — 블랙홀을 만들지 않습니다(S1b NS).

### 지연 중 커넥션 점유
- `executeQuery` 안에서 지연하므로 커넥션을 쥔 채 지연됩니다. S4 는 3회 모두 응답 10/15 로 가장 결정적이었습니다.

### 실측 지표
- 준비(attach) 6326, 주입 832/868/1144, 원복 865/878/964, 주입 확인 ACTIVE 7/7.
- S2(3000ms)는 쿼리 실행마다 지연이 붙어 39.2초(3회)로 Toxiproxy 와 비슷했습니다. S7(예외)은 59ms 에 500.

## Chaos Monkey for Spring Boot (`cm4sb`)

### 설치·권한
- 4.0.0 이 Boot 4 를 지원합니다. 앱 소스를 바꾸지 않고 빌드 산출물에 덧붙였습니다: `PropertiesLauncher` + `-Dloader.path`로 추가 jar 4개를 읽힙니다(`-cm4sb` 변형). `spring-boot-restclient`·`spring-boot-http-client`는 POM 에서 provided 인데 실제로는 클래스 검사 단계에서 필요했습니다.
- 기동 env 로 `chaos-monkey` 프로필, `chaos.monkey.enabled=false`, actuator 노출, `watcher.repository=true`를 줍니다. 실행 중에는 actuator HTTP 로 켜고 끕니다. 추가 권한이 없습니다.

### 아키텍처
- JVM 라이브러리라 아키텍처 영향이 없습니다.

### 원복 방식·책임 주체
- 하니스가 `/actuator/chaosmonkey/disable` 후 assault 를 기본값으로 되돌립니다. `disable`은 assault 설정을 지우지 않습니다.

### 조용한 실패
- 잘못된 assault 요청(예: 예외 인자 키를 `className`으로 보냄)은 500 이지만 **이전 assault 설정은 그대로 남습니다**. 그래서 상태 확인은 `enabled`만이 아니라 assault 내용까지 비교합니다(`active`/`clean`/`mismatch`). 확인이 도구 자기 보고라 ⓢ.

### BLACKHOLE 실패 단계
- 해당 없음 — 블랙홀을 만들지 않습니다(S1b NS).

### 지연 중 커넥션 점유
- Repository 메서드 앞에서 지연합니다. S4 는 15요청 모두 2.1초 안에 응답해(3회) **풀 고갈이 재현되지 않았습니다** — 지연 중 커넥션을 쥐지 않는 것으로 보입니다(추측, 코드 경로로 확인하지 않음).

### 실측 지표
- 주입 1057/1086/1153(assault 설정 + enable + 상태 확인), 원복 443/448/473, 주입 확인 ACTIVE 7/7.
- S2(3000ms)는 Repository 호출 1회에만 지연이 붙어 3.0초. S7(예외)은 15ms 에 500.

## docker pause (`docker-pause`)

### 설치·권한
- docker CLI 만 있으면 됩니다. 추가 이미지·권한 없음(호스트 docker 접근은 필요).

### 아키텍처
- 영향 없음.

### 원복 방식·책임 주체
- 하니스가 `docker unpause`. `docker inspect`의 Paused 상태로 독립 확인.

### 조용한 실패
- 관측하지 못했습니다. DB 프로세스 전체가 멈추므로 범위 조절(특정 포트·특정 연결)이 불가능합니다.

### BLACKHOLE 실패 단계
- 프로세스 정지: 커널이 TCP 연결은 받지만(백로그) 애플리케이션이 응답하지 않습니다(추측 — 패킷 수준으로 확인하지 않음). 판정은 다른 블랙홀 도구와 같았습니다(15초 무응답).

### 지연 중 커넥션 점유
- 해당 없음 — 지연을 만들지 않습니다.

### 실측 지표
- 주입 43/47/60, 원복 46/49/74, 주입 확인 ACTIVE 3/3. 블랙홀(S1b) 하나만 지원합니다.

## Chaos Toolkit (실험기)

### 설치·권한
- 공식 이미지(`chaostoolkit/chaostoolkit`, 1.21.4)로 실행했습니다. 장애를 직접 만들지 않고 HTTP·프로세스 프로바이더로 다른 도구를 부릅니다. 이번에는 HTTP 만 써서 docker.sock 을 주지 않았습니다.
- 실험이 가설을 깨면(`deviated`) `chaos`가 non-zero 로 끝납니다. 컨테이너로 돌릴 때 종료 코드를 그대로 두면 Testcontainers 의 일회성 기동이 실패로 처리돼 저널을 꺼내기 전에 컨테이너가 정리됐습니다 — 셸로 감싸 종료 코드는 로그에만 남겼습니다.

### 아키텍처
- 공식 이미지가 arm64 를 지원합니다.

### 원복 방식·책임 주체
- 실험 JSON 의 `rollbacks`. 기본은 가설이 깨질 때만 실행되므로 `--rollback-strategy always`를 줘야 항상 원복합니다. 하니스가 실험 후 CM4SB 상태와 Toxiproxy 프록시를 직접 조회해 잔존을 확인합니다(표 4 "실험 후 잔존").

### 조용한 실패
- **저널의 `status`는 가설이 깨져도 `completed`입니다.** 깨졌는지는 별도 필드 `deviated`에 있습니다(1.21.4 실측). `status`만 보면 장애가 보인 실험을 정상으로 기록합니다 — 하니스는 둘을 합쳐 `deviated`로 기록합니다.
- 가설은 tolerance(예: 상태 200) 하나라서 "느리지만 성공"(3초 지연)과 정상을 구분하지 못합니다 — 3초 지연 실험은 `completed`가 됩니다.
- 액션 직후 곧바로 가설을 확인하므로 장애가 늦게 나타나는 도구(Toxiproxy 프록시 비활성 직후의 풀 커넥션)와 만나면 장애를 놓칩니다. 액션에 `"pauses": {"after": 3}`를 줬습니다.

### BLACKHOLE 실패 단계
- 해당 없음 — 부르는 도구가 정합니다.

### 지연 중 커넥션 점유
- 해당 없음 — 부르는 도구가 정합니다.

### 실측 지표
- 표 4: `s2-cm4sb-latency` completed(3초 지연은 "200" 가설을 통과), `s7-cm4sb-error` deviated(500), `s1-toxiproxy-down` failed — 가설 프로브가 15초 타임아웃으로 예외가 나면 CTK 는 `deviated`가 아니라 `failed`로 끝냅니다. 세 실험 모두 롤백 실행, 실험 후 잔존 없음.
