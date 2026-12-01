# 도구별 사용 특이 사항

> 근거: [spike 기록](spike-2026-11-30.md)(arm64 Docker Desktop, amd64 GitHub Actions), [3단계 spike 기록](spike-2026-12-01.md), 서비스 스택 self-test(`./gradlew serviceSelfTest`),
> 비교 실행 저널(`docs/reports/compare-journals/`). 의존성 경로 도구의 실측 지표는 2026-12-01 비교 실행 `20261201-085553-4f95`(arm64 Docker Desktop) 값이고,
> 자원 도구의 실측 지표는 2026-12-01 비교 실행 `20261201-212202-0b44`(같은 호스트) 값이고, Pumba stress 만 `--inject-cgroup`으로 바꾼 뒤의 재실행 `20261202-004001-bdca` 값입니다. 단위는 ms,
> `최소/중앙값/최대`입니다. command 주입기 수치에는 어댑터 오버헤드(일회성 `docker run` 등)가 포함됩니다 — 도구 자체의 반응 속도로 읽지 않습니다.
> 모든 도구에 같은 항목을 둡니다: 설치·권한, 아키텍처, 원복 방식·책임 주체, 조용한 실패, BLACKHOLE 실패 단계, 지연 중 커넥션 점유, 실측 지표.
> 자원 도구 4종(쉘 stress, ChaosBlade cpu/mem, stress-ng, Pumba stress)은 맨 끝에 있고, 공통 조건은 [자원 장애 공통 사항](#자원-장애-공통-사항)에 있습니다.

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

## 자원 장애 공통 사항

자원 도구 4종을 같은 조건에서 비교하려고 하니스가 정한 조건과, 그 조건에서 생기는 한계입니다.

### 실행 조건
- 대상은 petclinic 서비스 컨테이너(`eclipse-temurin:21-jre`)입니다. 서비스 컨테이너는 CPU·메모리 제한 없이 기동합니다.
- R1(CPU 포화): 시도 직전에 `docker update`로 CPU 1개(`--cpus 1`)를 걸고, 도구마다 워커 4개로 100% 부하를 겁니다. `docker stats` CPU가 80% 이상이면 주입된 것으로 봅니다.
- R2(메모리 압박): 시도 직전에 메모리 1024MiB 제한을 겁니다. 무부하 사용량 U0를 재고 여유 H = 1024 − U0의 60%를 점유량으로 정합니다(U0가 488MiB면 약 322MiB). 사용량이 U0 + 점유량의 60%를 넘으면 주입된 것으로 봅니다. 여유가 256MiB보다 작으면 그 시도는 INVALID입니다.
- 주입 확인과 원복 확인은 도구 응답이 아니라 `docker stats`(`scripts/injectors/observe-load.sh`)로 합니다. 그래서 4종 모두 매트릭스에서 independent입니다.
- 시도가 끝나면 CPU는 무제한, 메모리는 2GiB로 되돌리고 다시 읽어 확인합니다. 되돌리지 못하면 그 단위의 남은 시도를 돌리지 않습니다. 메모리를 기동 때 값(무제한)이 아니라 2GiB로 되돌리므로, 자원 시나리오는 다른 시나리오와 스택을 같이 쓰지 않습니다.

### 한계
- **제한은 JVM 기동 뒤에 겁니다.** JVM은 기동할 때 본 메모리(제한이 없으면 Docker 호스트 전체)와 CPU 수로 힙 최대 크기와 스레드 풀 크기를 정합니다. 그래서 R1·R2는 "처음부터 1코어·1GiB로 기동한 서비스"가 아니라 "기동 뒤 자원이 줄어든 서비스"를 잽니다. 처음부터 작은 제한으로 띄운 서비스의 동작과 다를 수 있습니다(추측 — 비교하지 않았습니다).
- **R2에서 컨테이너가 죽으면 하니스가 컨테이너를 다시 시작합니다.** 이때 재기동된 JVM은 1024MiB 제한을 보고 힙을 다시 잡으므로, 같은 셀의 다음 시도는 다른 구성의 JVM을 잽니다. 이번 실행(`20261201-212202-0b44`)에서는 R2 시도 9회 중 컨테이너가 죽은 시도가 없었습니다.
- 응답 시간은 판정 요청(`/owners?lastName=`) 한 번의 값입니다. 같은 조건의 무부하 응답은 spike에서 19~27ms였습니다(`--cpus 1`).

## 쉘 stress (`shell-stress`)

### 설치·권한
- 도구를 설치하지 않습니다. `docker exec`로 대상 컨테이너의 `sh`에서 부하를 겁니다. CPU는 워커 수만큼 `while :; do :; done`, 메모리는 `head -c <bytes> /dev/zero | tail | sleep 3600`입니다. `tail`이 개행 없는 입력 전체를 메모리에 쥔 채 `sleep`에 쓰려다 막혀 점유가 유지됩니다.
- 대상 이미지에 `sh`, `head`, `tail`, `sleep`, `setsid`가 있어야 합니다. petclinic 이미지에는 있습니다. 호스트 docker 접근 외의 권한은 필요 없습니다.
- 다른 자원 도구와 비교하는 기준 도구입니다.

### 아키텍처
- 대상 이미지의 쉘을 쓰므로 아키텍처 영향이 없습니다. arm64에서만 측정했습니다.

### 원복 방식·책임 주체
- 하니스(어댑터)가 끝냅니다. 부하 프로세스는 `setsid`로 새 프로세스 그룹으로 띄우고, PID는 호스트 쪽 상태 파일(`build/chaos-state/`)에 기록합니다. 원복할 때 `/proc/<pid>/cmdline`의 표식을 확인한 뒤 프로세스 그룹 전체에 SIGTERM을 보냅니다. 시간 제한이 없으므로 원복하지 않으면 부하가 남습니다.

### 조용한 실패
- 처음 구현은 `kill -TERM -- -<pgid>`로 그룹을 끝냈습니다. petclinic 이미지의 `sh`(dash) 내장 `kill`은 `--`를 받지 않아 `sh`만 끝나고 `tail`·`sleep`이 약 330MiB를 쥔 채 남았습니다. 원복 확인(`docker stats`)이 ACTIVE로 잡아 드러났고, 지금은 `kill -TERM -<pgid>`를 씁니다. 쉘마다 내장 명령의 문법이 다를 수 있으니 원복을 사용량으로 확인해야 합니다.
- 메모리 점유량이 컨테이너 한도를 넘으면 컨테이너 전체가 죽습니다(spike: 768MB 한도에서 U0 491MB + 300MB로 사망).

### BLACKHOLE 실패 단계
- 해당 없음 — 자원 장애 도구입니다.

### 지연 중 커넥션 점유
- 해당 없음 — 지연을 만들지 않습니다.

### 실측 지표
- 주입 99/102/113, 원복 94/101/186, 주입 확인 ACTIVE 6/6.
- R1: CPU 99~100%, 응답 112~157ms(3회 PASS). R2: 메모리 827~829/1024MB, 응답 17~19ms(3회 PASS).

## ChaosBlade cpu/mem (`chaosblade-res`)

### 설치·권한
- 2단계와 같은 ChaosBlade 1.8.2 tarball을 stack 범위 `prepare` 훅에서 대상 컨테이너에 `docker cp`로 한 번 복사합니다(준비 시간이 주입 시간에 섞이지 않게). 컨테이너 안에서 `blade create cpu fullload --cpu-count 4 --cpu-percent 100`을 실행합니다.
- 호스트 docker 접근 외의 권한은 필요 없습니다.

### 아키텍처
- tarball이 arm64·amd64 둘 다 있습니다(2단계와 같은 고정값). arm64에서만 측정했습니다.

### 원복 방식·책임 주체
- 하니스가 기록한 실험 UID로 `blade destroy <uid>`를 실행합니다. 1.8.2에서는 `--target/--action` 형식의 destroy가 실패했습니다(spike). 원복이 약 4.3초로 다른 자원 도구(0.1~0.5초)보다 깁니다.

### 조용한 실패
- **`mem load --mode ram --mem-percent <P>`는 컨테이너 기준이 아닙니다.** chaosblade-res mem load 의 --mem-percent 는 호스트 전체 사용률 목표(MemTotal 기준)라 컨테이너 바이트 목표를 맞출 수 없어 MEM_PRESSURE 는 N/S입니다. 호스트 `/proc/meminfo`의 MemTotal 대비 사용률이 P%가 될 때까지 채우므로, 32GB 호스트에서 P=1·2는 0MiB, P=5는 약 +700MiB, P=6은 약 +955MiB를 점유했습니다. 결과가 호스트의 다른 사용량에 따라 달라집니다(측정표: [decisions.md](decisions.md) "3단계 확인 기록: ChaosBlade mem-percent").
- `--mem-percent 85`로 처음 시도했을 때 ChaosBlade 부하 프로세스만 컨테이너 한도 안에서 OOM-kill되고 서비스는 살아 있었습니다. `blade create`는 성공을 돌려줬고 `docker stats`는 무부하 값으로 돌아왔습니다. 사용량으로 확인하지 않으면 장애가 걸린 것으로 오판합니다.

### BLACKHOLE 실패 단계
- 해당 없음 — 자원 장애 도구입니다.

### 지연 중 커넥션 점유
- 해당 없음 — 지연을 만들지 않습니다.

### 실측 지표
- 준비(blade 복사) 629, 주입 909/919/934, 원복 4342/4342/4425, 주입 확인 ACTIVE 3/3.
- R1: CPU 99~100%, 응답 22~121ms(3회 PASS). 같은 CPU 사용률에서 응답 하한(22ms)이 다른 도구(81ms 이상)보다 낮았습니다. 원인은 확인하지 않았습니다. R2: N/S.

## stress-ng (`stress-ng`)

### 설치·권한
- `fetchTools`가 고정된 이미지(`alexeiled/stress-ng`, `scripts/tools.lock`의 `stressng.image` 다이제스트)에서 정적 바이너리를 꺼내고, stack 범위 `prepare` 훅이 대상 컨테이너에 한 번 복사합니다. 대상 이미지에 라이브러리가 필요 없습니다.
- CPU는 `--cpu 4 --cpu-load 100`, 메모리는 `--vm 1 --vm-bytes <bytes> --vm-keep`입니다. 호스트 docker 접근 외의 권한은 필요 없습니다.

### 아키텍처
- 이미지가 다중 아키텍처 다이제스트로 고정돼 있습니다. arm64에서만 측정했습니다.

### 원복 방식·책임 주체
- 하니스가 쉘 stress와 같은 방식(호스트 상태 파일의 PID, cmdline 표식 확인, 프로세스 그룹 SIGTERM)으로 끝냅니다. 부하에 `--timeout 120s`를 주므로 원복이 실패해도 120초 뒤 스스로 끝납니다. 대신 120초보다 긴 실험에는 그대로 쓸 수 없습니다.

### 조용한 실패
- 메모리 부하가 컨테이너 한도를 넘으면 stress-ng 작업 프로세스만 OOM-kill되고 컨테이너는 살아 있을 수 있습니다(spike: 768MB 한도, `--vm-bytes 400M`에서 `running=true`, `OOMKilled=true`). 이때 부하는 사라지지만 stress-ng 명령은 오류 없이 시작돼 있습니다. 하니스는 판정 요청 직후 사용량을 다시 재서 부하가 사라졌으면 INVALID로 기록합니다.

### BLACKHOLE 실패 단계
- 해당 없음 — 자원 장애 도구입니다.

### 지연 중 커넥션 점유
- 해당 없음 — 지연을 만들지 않습니다.

### 실측 지표
- 준비(바이너리 복사) 106, 주입 131/135/141, 원복 91/102/139, 주입 확인 ACTIVE 6/6.
- R1: CPU 99%, 응답 96~130ms(3회 PASS). R2: 메모리 822~823/1024MB, 응답 18~20ms(3회 PASS).

## Pumba stress (`pumba-stress`)

### 설치·권한
- Pumba 컨테이너에 docker.sock을 마운트합니다 — 호스트 root 수준 권한입니다. Pumba가 stress-ng 보조 컨테이너(`ghcr.io/alexei-led/stress-ng`, `scripts/tools.lock`의 `pumba.stressImage` 다이제스트)를 띄웁니다.
- `--inject-cgroup`을 붙여 stress-ng를 대상 컨테이너 cgroup 안에서 돌립니다. 기본 모드(대상 아래 자식 cgroup)는 GitHub 러너(cgroup v2, systemd 드라이버)에서 부하가 대상의 `docker stats`에 잡히지 않아 주입 확인이 INACTIVE가 됩니다. 이 옵션에는 stress 이미지의 `/cg-inject`가 필요합니다([decisions.md](decisions.md) D-39).
- 대상 컨테이너 안에 아무것도 복사하지 않습니다. 대상 이미지에 쉘이 없어도 쓸 수 있습니다.

### 아키텍처
- Pumba 1.6.0과 stress 이미지 모두 다중 아키텍처입니다. 로컬(arm64, cgroup v2)에서 동작을 확인했고, CI(amd64) 결과는 [decisions.md](decisions.md) "3단계 확인 기록: Pumba stress" 표의 CI 열에 기록합니다.

### 원복 방식·책임 주체
- 원복 책임이 Pumba 프로세스에 묶입니다. `docker stop -t 20`(SIGTERM)을 받으면 Pumba가 보조 컨테이너까지 지웁니다. `docker rm -f`(SIGKILL)만 하면 보조 컨테이너와 부하가 남습니다. 어댑터는 stop → rm 순서로 끝내고, 남은 보조 컨테이너는 Pumba가 붙인 라벨로 찾아 지웁니다. `--duration 120s`이므로 원복이 실패해도 120초 뒤 끝납니다.

### 조용한 실패
- 보조 컨테이너에 하니스의 `test-run` 라벨을 붙일 수 없습니다. Pumba가 붙이는 `com.gaiaadm.pumba.kind=stress`, `com.gaiaadm.pumba.target=<대상 컨테이너 ID>` 라벨로만 찾을 수 있습니다. 하니스는 스택 종료 때 이 두 라벨로 정리하고, 누수 검사는 `scripts/verify-no-leaks.sh --stress-image`로 합니다. 이 검사는 호스트 전체를 보므로 같은 호스트에서 다른 Pumba stress 실험이 돌고 있으면 그것도 누수로 잡습니다.
- `-d`로 띄우면 명령이 부하가 걸리기 전에 반환합니다. 어댑터가 부하를 관측할 때까지 기다리므로 주입 소요가 약 1.9초입니다.

### BLACKHOLE 실패 단계
- 해당 없음 — 자원 장애 도구입니다.

### 지연 중 커넥션 점유
- 해당 없음 — 지연을 만들지 않습니다.

### 실측 지표
- run `20261202-004001-bdca`(`--inject-cgroup`): 주입 1873/1896/3476(부하 관측 대기 포함), 원복 476/487/548, 주입 확인 ACTIVE 6/6.
- R1: CPU 98~103%, 응답 113~189ms(3회 PASS). R2: 메모리 816~817/1024MB, 응답 18~26ms(3회 PASS).
- 기본 모드였던 직전 실행(`20261201-212202-0b44`)은 주입 1884/1885/1948, R1 CPU 98~99%·응답 81~160ms, R2 메모리 822~823/1024MB·응답 20~23ms로, 판정은 같았습니다.
