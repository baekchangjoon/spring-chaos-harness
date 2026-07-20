# spring-db-chaos-tests 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Testcontainers 자체 소유 하니스로 6개 Spring 서비스에 DB 장애를 결정적으로 주입해 복원력 격차를 드러내는 out-of-process 블랙박스 카오스 테스트를 구축한다.

**Architecture:** 단일 `ChaosStack`(JUnit5 확장)이 `ChaosTarget` 데이터 정의를 받아 DB+Toxiproxy+보조의존(Redis/Kafka healthy, diary=WireMock)+서비스 컨테이너를 기동한다. 네트워크 장애는 Toxiproxy, SQL 병리는 side JDBC(PG/MySQL 어댑터)로 주입한다. 시나리오(S1~S6)는 서비스별로 파라미터화된다. 게이트(SelfTest+Precondition)와 리포트(DbChaos)는 태그·task로 분리한다.

**Tech Stack:** Java 21, Gradle, JUnit5, Testcontainers(mysql/postgresql/kafka/toxiproxy), REST Assured, Awaitility, AssertJ, WireMock, Docker.

## Global Constraints

- Java toolchain 21(기존 `tainted-spring-blackbox-tests`와 동일).
- Awaitility 기본값 `atMost(30s)`, `pollInterval(500ms)`. `Thread.sleep` 금지.
- 대상 레포 무수정(블랙박스). 서비스 DB 연결은 `SPRING_DATASOURCE_URL/USERNAME/PASSWORD` env 오버라이드로 Toxiproxy 경유.
- Redis 키(확정): auth-user=`SPRING_DATA_REDIS_HOST/PORT`, mindgraph=`SPRING_REDIS_HOST/PORT`.
- Kafka·Redis는 healthy 컨테이너 제공, diary는 WireMock 스텁, petclinic은 `mysql` 프로파일+buildpacks.
- 대상 서비스 시나리오 red = 발견(하니스 실패 아님). 게이트는 SelfTest+Precondition에만 적용.
- 컨테이너는 고유 `test-run` 라벨로 격리, 종료 후 잔존 0 검증(REQ-013).
- 실제 Docker 이미지 빌드/컨테이너 기동(Phase 0~)은 로컬 Docker 실행 필요.

## 파일 구조

```
build.gradle, settings.gradle
src/test/java/com/chaos/
  support/ChaosTarget.java     # 서비스 서술 값 객체 + REGISTRY
  support/DbKind.java          # MYSQL|POSTGRES
  support/Stimulus.java        # HTTP_WRITE|KAFKA_PUBLISH|SIDE_JDBC_SEED
  support/ChaosStack.java      # JUnit5 확장: 컨테이너 배선/기동/teardown
  support/Faults.java          # 네트워크 토식 API(Toxiproxy)
  support/SqlFaults.java       # 인터페이스 + TempFileCapable(별도)
  support/PgSqlFaults.java     # PG 어댑터(TempFileCapable 구현)
  support/MySqlFaults.java     # MySQL 어댑터(TempFileCapable 미구현)
  support/DbChaos.java, Precondition.java, HarnessSelfTestTag.java  # @Tag 마커
  support/GapReport.java       # 리포트 수집·산출
  selftest/HarnessSelfTest.java
  scenario/DbChaosScenarios.java   # S1~S6 파라미터화 베이스
  {AuthUser,Community,Analytics,Mindgraph,Diary,Petclinic}DbChaosTest.java
  report/GapReportTest.java
  build/BuildTaskTest.java
  leak/LeakGateTest.java
docs/resilience-gap-report.md   # 산출물(생성)
```

---

## Phase 0 — 스파이크(diary, PG+Kafka): 실현성 검증

### Task 1: 프로젝트 빌드 구성
**REQ-IDs:** (기반)
**Files:** Create `build.gradle`, `settings.gradle`, `src/test/resources/junit-platform.properties`

- [ ] **Step 1: settings.gradle 작성**
```groovy
rootProject.name = 'spring-db-chaos-tests'
```
- [ ] **Step 2: build.gradle 작성**
```groovy
plugins { id 'java' }
group = 'com.chaos'; version = '0.1.0'
java { toolchain { languageVersion = JavaLanguageVersion.of(21) } }
repositories { mavenCentral() }
dependencies {
    testImplementation platform('org.junit:junit-bom:5.11.4')
    testImplementation platform('org.testcontainers:testcontainers-bom:1.20.4')
    testImplementation 'org.junit.jupiter:junit-jupiter'
    testImplementation 'org.junit.jupiter:junit-jupiter-params'
    testImplementation 'org.testcontainers:junit-jupiter'
    testImplementation 'org.testcontainers:postgresql'
    testImplementation 'org.testcontainers:mysql'
    testImplementation 'org.testcontainers:kafka'
    testImplementation 'org.testcontainers:toxiproxy'
    testImplementation 'org.postgresql:postgresql:42.7.4'
    testImplementation 'com.mysql:mysql-connector-j:9.1.0'
    testImplementation 'io.rest-assured:rest-assured:5.5.0'
    testImplementation 'org.awaitility:awaitility:4.2.2'
    testImplementation 'org.assertj:assertj-core:3.26.3'
    testImplementation 'org.wiremock:wiremock-standalone:3.9.2'
    testRuntimeOnly 'org.junit.platform:junit-platform-launcher'
}
test {                       // 기본 게이트: SelfTest + Precondition 만
    useJUnitPlatform {
        includeTags = project.hasProperty('tags') ? project.property('tags').split(',') as Set : ['HarnessSelfTest', 'Precondition']
    }
    outputs.upToDateWhen { false }
    testLogging { events 'passed','skipped','failed'; exceptionFormat = 'full' }
}
tasks.register('dbChaos', Test) {   // 리포트 산출(non-gating)
    useJUnitPlatform { includeTags 'DbChaos' }
    outputs.upToDateWhen { false }
    ignoreFailures = true            // red-by-design 이 빌드를 실패시키지 않음
}
```
- [ ] **Step 3: junit-platform.properties**
```properties
junit.jupiter.execution.parallel.enabled=false
```
- [ ] **Step 4: 빌드 확인** — Run: `./gradlew help` (wrapper 없으면 `gradle wrapper --gradle-version 8.10` 먼저) Expected: BUILD SUCCESSFUL
- [ ] **Step 5: Commit** — `git add -A && git commit -m "build: gradle 하니스 스캐폴딩"`

### Task 2: 마커·열거·ChaosTarget 값 객체
**REQ-IDs:** REQ-001, REQ-006a~f
**Files:** Create `support/{DbKind,Stimulus,DbChaos,Precondition,HarnessSelfTestTag,ChaosTarget}.java`
**Interfaces — Produces:**
- `enum DbKind { MYSQL, POSTGRES }`
- `enum Stimulus { HTTP_WRITE, KAFKA_PUBLISH, SIDE_JDBC_SEED }`
- `@Tag("DbChaos") @interface DbChaos`, `@Tag("Precondition") @interface Precondition`, `@Tag("HarnessSelfTest") @interface HarnessSelfTestTag`
- `record ChaosTarget(String name, DbKind db, String schema, int port, String healthPath, String baselineReadPath, Stimulus stimulus, boolean needsRedis, String redisHostKey, String redisPortKey, boolean needsKafka, boolean needsDiaryStub, ImageSource image)` + `sealed interface ImageSource { record Dockerfile(String path) ; record Buildpacks(String modulePath, String tag) }`

- [ ] **Step 1: 열거·마커 작성**(위 시그니처 그대로)
- [ ] **Step 2: ChaosTarget record 작성**
- [ ] **Step 3: 컴파일 확인** — Run: `./gradlew compileTestJava` Expected: SUCCESS
- [ ] **Step 4: Commit**

### Task 3: ChaosStack — diary 스택 기동(PG+Toxiproxy+Kafka)
**REQ-IDs:** REQ-001, REQ-002
**Files:** Create `support/ChaosStack.java`
**Interfaces — Consumes:** `ChaosTarget`. **Produces:** `ChaosStack.forTarget(ChaosTarget)`; `String baseUri()`; `Faults faults()`; `Connection sideConnection()`; `void start()/close()`; JUnit5 `BeforeAll/AfterAll` 연동.

- [ ] **Step 1: 실패 테스트 작성** `DiaryPreconditionTest`(임시)
```java
@Precondition
class DiaryPreconditionTest {
  static final ChaosTarget DIARY = new ChaosTarget("diary", DbKind.POSTGRES, "diary", 8082,
      "/actuator/health", "/actuator/health", Stimulus.HTTP_WRITE,
      false, null, null, true, false, new ChaosTarget.Dockerfile("/Users/changjoonbaek/workspace_claude-code/tainted-spring-diary"));
  @Test void health_up_and_baseline_2xx() throws Exception {
    try (ChaosStack s = ChaosStack.forTarget(DIARY)) {
      s.start();
      given().baseUri(s.baseUri()).when().get("/actuator/health").then().statusCode(200).body("status", equalTo("UP"));
    }
  }
}
```
- [ ] **Step 2: 실패 확인** — Run: `./gradlew test --tests DiaryPreconditionTest` Expected: FAIL(ChaosStack 미정의)
- [ ] **Step 3: ChaosStack 구현**
  - 고유 라벨 `Map.of("test-run", runId)`(runId = `ChaosStack` static, `UUID` 대신 `System.getenv` 없으면 `"chaos-"+counter`)로 모든 컨테이너에 `withLabel`.
  - `Network net = Network.newNetwork()`.
  - DB: `PostgreSQLContainer("postgres:18.1").withNetwork(net).withNetworkAliases("db").withDatabaseName(schema).withUsername("postgres").withPassword("postgrespw")`.
  - Toxiproxy: `ToxiproxyContainer("ghcr.io/shopify/toxiproxy:2.11.0").withNetwork(net)`; `proxy = toxi.getProxy("db", 5432)`.
  - Kafka(needsKafka): `KafkaContainer("confluentinc/cp-kafka:7.7.1").withNetwork(net).withNetworkAliases("kafka")`.
  - 서비스: `GenericContainer(image)` `.withNetwork(net)` `.withEnv("SPRING_PROFILES_ACTIVE","docker")` `.withEnv("SPRING_DATASOURCE_URL","jdbc:postgresql://toxiproxy:"+proxy.getOriginalProxyPort()+"/"+schema)` `.withEnv("SPRING_DATASOURCE_USERNAME","postgres")` `.withEnv("SPRING_DATASOURCE_PASSWORD","postgrespw")` `.withEnv("SPRING_KAFKA_BOOTSTRAP_SERVERS","kafka:9092")` `.withExposedPorts(port)` `.waitingFor(Wait.forHttp(healthPath).forPort(port).forStatusCode(200).withStartupTimeout(Duration.ofMinutes(3)))`.
  - `baseUri()` = `http://host:mappedPort`. `sideConnection()` = DriverManager로 Toxiproxy 경유(또는 DB 직결 host port) — SQL 병리·프로브용.
  - `close()`에서 역순 stop; Ryuk가 라벨 컨테이너 reap.
- [ ] **Step 4: 통과 확인** — Run: `./gradlew test --tests DiaryPreconditionTest` Expected: PASS(로컬 Docker 필요)
- [ ] **Step 5: Commit**

### Task 4: Faults — 네트워크 토식(Toxiproxy)
**REQ-IDs:** REQ-003, REQ-004
**Files:** Create `support/Faults.java`
**Interfaces — Produces:** `dbDown()/dbRecover()`, `dbLatency(long ms)`, `dbResetPeer()`, `dbTimeout()`, `dbBandwidthLimit(long kbps)`, `clearToxics()`.

- [ ] **Step 1: self-test 실패 작성** `HarnessSelfTest#dbDownBlocksProbe`
```java
@HarnessSelfTestTag
class HarnessSelfTest {
  @Test void dbDownBlocksProbe() throws Exception {
    try (ChaosStack s = ChaosStack.forTarget(DIARY)) { s.start();
      s.faults().dbDown();
      assertThatThrownBy(() -> { try (var c = s.probeConnection()) { c.createStatement().execute("select 1"); } })
        .isInstanceOf(SQLException.class);
      s.faults().dbRecover();
      await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500))
        .untilAsserted(() -> { try (var c = s.probeConnection()) { assertThat(c.isValid(2)).isTrue(); } });
    }
  }
}
```
- [ ] **Step 2: 실패 확인** Run: `./gradlew test --tests HarnessSelfTest` Expected: FAIL
- [ ] **Step 3: Faults 구현** — Toxiproxy Proxy API: `dbDown`=`proxy.setEnabled(false)` 또는 `toxics().bandwidth`로 0; `dbLatency`=`toxics().latency("lat", DOWNSTREAM, ms)`; `dbResetPeer`=`toxics().resetPeer(...)`; `dbTimeout`=`toxics().timeout(...)`; `dbBandwidthLimit`=`toxics().bandwidth(...)`. `dbRecover`=`setEnabled(true)`+`clearToxics()`.
- [ ] **Step 4: 통과 확인** Expected: PASS
- [ ] **Step 5: Commit**

### Task 5: Phase 0 게이트 확인(diary precondition + 3 self-test)
**REQ-IDs:** REQ-001, REQ-002, REQ-003(부분), REQ-004
- [ ] **Step 1:** `HarnessSelfTest`에 `dbLatencyDelaysProbe`, `dbDownFailsServiceEndpoint`(REQ-002 우회 실증: `dbDown()` 후 diary write/read 엔드포인트가 5xx/에러) 추가
- [ ] **Step 2:** Run `./gradlew test`(기본 게이트) Expected: PASS, 무한 hang 없음
- [ ] **Step 3: 누수 스팟 체크** Run `docker ps -a --filter label=test-run` Expected: 0
- [ ] **Step 4: Commit** + **STOP-GATE**: Phase 0 결과(이미지 빌드/Kafka/우회 성공 여부, KafkaHealthIndicator 대응 필요 여부)를 사용자에게 보고하고 Phase 1 진행 확인.

---

## Phase 1 — 나머지 ChaosTarget · SQL 어댑터 · self-test 완성

### Task 6: ChaosTarget REGISTRY(6서비스)
**REQ-IDs:** REQ-001, REQ-012
**Files:** Modify `support/ChaosTarget.java`(REGISTRY 추가), `support/ChaosStack.java`(MySQL/Redis/WireMock/buildpacks 분기)
- [ ] **Step 1:** 6개 ChaosTarget 정의(값): community(MySQL,8085,`/internal/posts`,Kafka), analytics(PG,8086,`/internal/analytics/global`,Kafka,SIDE_JDBC_SEED), auth-user(MySQL,8081,`/api/v1/me`,Redis=`SPRING_DATA_REDIS_*`, 로그인 시드), mindgraph(PG,8083,graph read,Redis=`SPRING_REDIS_*`+Kafka+diaryStub), diary(Phase0), petclinic(MySQL,8080,`/vets`,Buildpacks(`/Users/changjoonbaek/github_spring-petclinic/spring-petclinic`,`petclinic-chaos:local`), 프로파일 mysql).
- [ ] **Step 2:** ChaosStack에 `DbKind.MYSQL` → `MySQLContainer("mysql:9.5")` 분기, Redis(`GenericContainer redis:7`) needsRedis 시 기동 + 확정 키 env, needsDiaryStub 시 WireMock 컨테이너/스텁(`/internal/diaries/{id}/content`), Buildpacks 이미지 빌드(1회, `ImageFromDockerfile` 대신 사전 `mvnw spring-boot:build-image` 호출 헬퍼 + 태그 존재 시 재사용).
- [ ] **Step 3:** 각 서비스 `precondition_*` 테스트(파라미터화) Run `./gradlew test` Expected: PASS(6서비스)
- [ ] **Step 4: Commit**

### Task 7: SqlFaults 인터페이스 + PG/MySQL 어댑터
**REQ-IDs:** REQ-005
**Files:** Create `support/{SqlFaults,PgSqlFaults,MySqlFaults}.java`
**Interfaces — Produces:** `interface SqlFaults { AutoCloseable holdRowLock(String table, Object id); void induceDeadlock(String table, Object id1, Object id2); }`; `interface TempFileCapable { void fillTempFiles(); }`; `PgSqlFaults implements SqlFaults, TempFileCapable`; `MySqlFaults implements SqlFaults`(TempFileCapable 미구현).
- [ ] **Step 1~4:** 각 메서드 self-test(REQ-005 6개 AC: pgRowLock/pgDeadlock/pgTempFile/mysqlRowLock/mysqlDeadlock/mysqlTempFileAbsent[리플렉션: `assertThat(TempFileCapable.class.isAssignableFrom(MySqlFaults.class)).isFalse()`]) → 구현 → PASS → Commit. 락은 side 트랜잭션 begin→프로브 시도→assert→rollback 순서.

### Task 8: 네트워크 self-test 잔여(reset/timeout/bandwidth)
**REQ-IDs:** REQ-003
- [ ] REQ-003의 `dbResetPeer/dbTimeout/dbBandwidthLimit` self-test AC 3개 작성→PASS→Commit.

---

## Phase 2 — 시나리오(S1~S6) 파라미터화

### Task 9: DbChaosScenarios 베이스 + S1~S6
**REQ-IDs:** REQ-006a~f, REQ-007
**Files:** Create `scenario/DbChaosScenarios.java`, 서비스별 `*DbChaosTest.java`(얇은 파라미터 제공자)
**Interfaces — Produces:** `abstract class DbChaosScenarios { abstract ChaosTarget target(); }` + `@DbChaos` 6 메서드.
- [ ] **Step 1:** 베이스에 공통 골격 헬퍼 `runScenario(name, faultInjection, desiredAssertion)`: baseline 확립(실패 시 `Assumptions.assumeTrue`) → 주입 → verdict 기록(GapReport) → 복구 → 복귀 assert.
- [ ] **Step 2:** S1~S6 각 메서드 작성(`@DisplayName("REQ-006a: S1 DB down …")` 등), 최소합격/이상 신호 판정, 무한 hang은 Awaitility 타임아웃.
- [ ] **Step 3:** 서비스별 서브클래스(target()만 오버라이드) 6개.
- [ ] **Step 4:** Run `./gradlew dbChaos` Expected: 완주(일부 red=발견, ignoreFailures로 빌드 성공), verdict 기록됨.
- [ ] **Step 5: Commit**

---

## Phase 3 — 리포트 · 게이트 · 누수 · 문서

### Task 10: GapReport 산출
**REQ-IDs:** REQ-008
**Files:** Create `support/GapReport.java`, `report/GapReportTest.java`
- [ ] verdict 수집(스레드세이프) → `docs/resilience-gap-report.md`에 셀 스키마 `{verdict,min_signal_met,ideal_signal_met,evidence}` Markdown 매트릭스 산출. `GapReportTest#generatesMatrixWithSignals`로 검증. Commit.

### Task 11: 게이트/task 분리 검증
**REQ-IDs:** REQ-010, REQ-007
**Files:** Create `build/BuildTaskTest.java`
- [ ] `BuildTaskTest#defaultTestRunsGateOnly`(기본 test가 DbChaos 미포함 확인 — 태그 필터/GradleRunner 또는 실행 로그 검사), `#preconditionHardFails`. Commit.

### Task 12: 누수 게이트
**REQ-IDs:** REQ-013
**Files:** Create `leak/LeakGateTest.java`
- [ ] `LeakGateTest#noResidualContainers`: 스택 1회 기동·종료 후 `docker ps -aq --filter label=test-run=<runId>`가 빈 결과. Commit.

### Task 13: 문서 업로드(REQ-011 close)
**REQ-IDs:** REQ-011
- [ ] `docs/db-chaos-guide.md`(작성 완료) + 산출된 gap-report를 Drive `Markdown/spring-db-chaos-tests/` + Evernote 업로드, `publish-manifest.json`에 URL/GUID 기록, 매트릭스 🟢 갱신.

---

## Self-Review

1. **Spec coverage:** REQ-001(Task3,6)·002(Task3,5)·003(Task4,8)·004(Task4)·005(Task7)·006a~f(Task9)·007(Task9,11)·008(Task10)·009(Task4,9 반복실행)·010(Task11)·011(Task13)·012(Task6)·013(Task12) — 전 REQ에 task 대응. ✅
2. **Placeholder scan:** 각 Task에 구체 코드/명령/기대값. Phase 1~3의 반복 서비스는 Phase 0 템플릿을 파라미터화(DRY). ✅
3. **Type consistency:** `ChaosStack.forTarget`, `faults()`, `probeConnection()`, `SqlFaults`/`TempFileCapable`, `@DbChaos/@Precondition/@HarnessSelfTestTag` 명칭 일관. ✅

## 완료 정의

요구사항명세 추적 매트릭스가 대상(18) 기준 100% green(대상 서비스 복원력 red는 산출물로 제외), 누수 0, 보강 문서 업로드.
