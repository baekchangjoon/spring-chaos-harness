package com.chaos.support;

import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.ToxiproxyContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * 하나의 {@link ChaosTarget}에 대해 DB + Toxiproxy + (보조의존) + 서비스 컨테이너를
 * 기동·배선하고, 서비스 base URI와 {@link Faults} 핸들을 노출한다.
 *
 * <p>서비스의 JDBC DB 연결은 Toxiproxy 프록시(:8666)를 경유하도록 SPRING_DATASOURCE_URL을
 * 오버라이드한다. {@link #probeConnection()}은 동일 프록시를 경유(네트워크 장애 영향 O),
 * {@link #directDbConnection()}은 DB에 직결(SQL 병리/시드용, 네트워크 장애 영향 X)한다.
 *
 * <p>보조 의존성(Redis/Kafka)은 DB를 유일한 독립변수로 격리하기 위해 healthy 하게 두거나
 * (Kafka는 Phase 0에서 health 지표를 비활성) 제공한다.
 */
public class ChaosStack implements AutoCloseable {

    /** 누수 검증용 고유 라벨(REQ-013). */
    public static final String RUN_ID = "chaos-" + Long.toHexString(ProcessHandle.current().pid());

    private static final int PROXY_PORT = 8666;

    private final ChaosTarget target;
    private final Network net = Network.newNetwork();

    private JdbcDatabaseContainer<?> db;
    private ToxiproxyContainer toxiproxy;
    private GenericContainer<?> redis;
    private org.testcontainers.kafka.ConfluentKafkaContainer kafka;
    private GenericContainer<?> service;
    private Proxy proxy;
    private Faults faults;

    private ChaosStack(ChaosTarget target) {
        this.target = target;
    }

    public static ChaosStack forTarget(ChaosTarget target) {
        return new ChaosStack(target);
    }

    public void start() {
        db = newDbContainer();
        db.withNetwork(net).withNetworkAliases("db").withLabel("test-run", RUN_ID);
        db.start();

        toxiproxy = new ToxiproxyContainer(DockerImageName.parse("ghcr.io/shopify/toxiproxy:2.11.0"))
                .withNetwork(net)
                .withNetworkAliases("toxiproxy")
                .withLabel("test-run", RUN_ID);
        toxiproxy.start();

        try {
            ToxiproxyClient client = new ToxiproxyClient(toxiproxy.getHost(), toxiproxy.getControlPort());
            proxy = client.createProxy("dbproxy", "0.0.0.0:" + PROXY_PORT, "db:" + target.dbPort());
        } catch (IOException e) {
            throw new IllegalStateException("Toxiproxy 프록시 생성 실패", e);
        }
        faults = new Faults(proxy);

        service = new GenericContainer<>(DockerImageName.parse(target.image()))
                .withNetwork(net)
                .withLabel("test-run", RUN_ID)
                .withLogConsumer(new org.testcontainers.containers.output.Slf4jLogConsumer(
                        org.slf4j.LoggerFactory.getLogger("svc." + target.name())))
                .withEnv("SPRING_PROFILES_ACTIVE", target.profile())
                .withEnv("SPRING_DATASOURCE_URL", serviceJdbcUrl())
                .withEnv("SPRING_DATASOURCE_USERNAME", db.getUsername())
                .withEnv("SPRING_DATASOURCE_PASSWORD", db.getPassword())
                .withExposedPorts(target.port())
                .waitingFor(Wait.forHttp(target.healthPath())
                        .forPort(target.port())
                        .forStatusCode(200)
                        .withStartupTimeout(Duration.ofMinutes(3)));

        if (target.needsRedis()) {
            redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
                    .withNetwork(net)
                    .withNetworkAliases("redis")
                    .withExposedPorts(6379)
                    .withLabel("test-run", RUN_ID);
            redis.start();
            service.withEnv(target.redisHostKey(), "redis")
                    .withEnv(target.redisPortKey(), "6379");
        }

        if (target.needsKafka()) {
            // @KafkaListener 컨슈머가 startup 에 브로커를 필요로 하므로 healthy Kafka 를 제공한다.
            // (장애는 DB 경로에만 주입 — Kafka 는 격리를 위해 정상 유지)
            kafka = new org.testcontainers.kafka.ConfluentKafkaContainer(
                    DockerImageName.parse("confluentinc/cp-kafka:7.7.1"))
                    .withNetwork(net)
                    .withNetworkAliases("kafka")
                    .withListener("kafka:19092")
                    .withLabel("test-run", RUN_ID);
            kafka.start();
            service.withEnv("SPRING_KAFKA_BOOTSTRAP_SERVERS", "kafka:19092");
        }

        if (target.needsDiaryStub()) {
            // diary(HTTP) 의존은 이 스택 범위 밖 — 더미로 두고 DB 경로만 본다.
            service.withEnv("SERVICES_DIARY_URL", "http://localhost:1");
        }

        service.start();
    }

    private JdbcDatabaseContainer<?> newDbContainer() {
        if (target.db() == DbKind.POSTGRES) {
            return new PostgreSQLContainer<>(DockerImageName.parse("postgres:18.1"))
                    .withDatabaseName(target.schema());
        }
        // mysql:9.5 는 이 환경에서 데이터 디렉터리 초기화 실패("data directory unusable").
        // 서비스는 JDBC 로만 접속하므로 안정적인 8.0 을 테스트 DB 로 쓴다.
        return new MySQLContainer<>(DockerImageName.parse("mysql:8.0"))
                .withDatabaseName(target.schema());
    }

    private String serviceJdbcUrl() {
        String base = "jdbc:" + target.jdbcScheme() + "://toxiproxy:" + PROXY_PORT + "/" + target.schema();
        return target.db() == DbKind.MYSQL
                ? base + "?allowPublicKeyRetrieval=true&useSSL=false"
                : base;
    }

    public String baseUri() {
        return "http://" + service.getHost() + ":" + service.getMappedPort(target.port());
    }

    public Faults faults() {
        return faults;
    }

    /** DB 엔진별 SQL 병리 어댑터(직결 커넥션 사용). */
    public SqlFaults sqlFaults() {
        return target.db() == DbKind.POSTGRES
                ? new PgSqlFaults(this::directDbConnection)
                : new MySqlFaults(this::directDbConnection);
    }

    /** 프록시 경유 호스트측 커넥션(네트워크 장애 영향 O — 주입 정확성 프로브용). */
    public Connection probeConnection() throws SQLException {
        String url = "jdbc:" + target.jdbcScheme() + "://" + toxiproxy.getHost()
                + ":" + toxiproxy.getMappedPort(PROXY_PORT) + "/" + target.schema()
                + (target.db() == DbKind.MYSQL ? "?allowPublicKeyRetrieval=true&useSSL=false" : "");
        return DriverManager.getConnection(url, db.getUsername(), db.getPassword());
    }

    /** DB 직결 호스트측 커넥션(네트워크 장애 영향 X — SQL 병리/시드용). */
    public Connection directDbConnection() throws SQLException {
        String url = "jdbc:" + target.jdbcScheme() + "://" + db.getHost()
                + ":" + db.getMappedPort(target.dbPort()) + "/" + target.schema()
                + (target.db() == DbKind.MYSQL ? "?allowPublicKeyRetrieval=true&useSSL=false" : "");
        return DriverManager.getConnection(url, db.getUsername(), db.getPassword());
    }

    public ChaosTarget target() {
        return target;
    }

    /**
     * 모든 종료 경로에서 전량 teardown 을 보장한다(REQ-013). 한 컨테이너의 stop() 이 던져도
     * 나머지 정리를 계속하고, 발생한 예외는 suppressed 로 묶어 마지막에 보고한다.
     * (Testcontainers stop() 은 실패 시 예외를 재던지므로 순차 호출만으로는 누수가 난다.)
     */
    @Override
    public void close() {
        RuntimeException failures = null;
        for (AutoCloseable resource : new AutoCloseable[]{service, kafka, redis, toxiproxy, db, net}) {
            if (resource == null) {
                continue;
            }
            try {
                resource.close();
            } catch (Exception e) {
                if (failures == null) {
                    failures = new IllegalStateException("스택 teardown 중 오류 발생");
                }
                failures.addSuppressed(e);
            }
        }
        if (failures != null) {
            throw failures;
        }
    }
}
