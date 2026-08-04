package com.chaos.support;

import com.github.dockerjava.api.model.ExposedPort;
import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.ToxiproxyContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * 하나의 {@link ChaosTarget}에 대해 인프라 의존성(DB/Kafka/Redis) + Toxiproxy + 서비스
 * 컨테이너를 기동·배선하고, 서비스 base URI와 의존성별 {@link Faults} 핸들을 노출한다.
 *
 * <p><b>모든 의존성 트래픽은 Toxiproxy를 경유한다</b> — 의존성마다 고유 프록시 포트를 쓰며
 * ({@link Dependency}), 서비스 env를 그 포트로 오버라이드한다. 따라서 어떤 의존성에도
 * 동일한 방식으로 장애를 주입할 수 있다.
 *
 * <p>Kafka는 브로커가 광고(advertised listener)하는 주소로 클라이언트가 재접속하므로,
 * 프록시를 우회하지 않도록 <b>toxiproxy 주소를 광고</b>하게 설정한다.
 *
 * <p>{@link #probeConnection()}은 DB 프록시 경유(네트워크 장애 영향 O),
 * {@link #directDbConnection()}은 DB 직결(SQL 병리/시드용, 네트워크 장애 영향 X)이다.
 */
public class ChaosStack implements AutoCloseable {

    /** 누수 검증용 고유 라벨(REQ-013). */
    public static final String RUN_ID = "chaos-" + Long.toHexString(ProcessHandle.current().pid());

    private final ChaosTarget target;
    private final Network net = Network.newNetwork();
    private final Map<Dependency, Faults> faults = new EnumMap<>(Dependency.class);

    private JdbcDatabaseContainer<?> db;
    private ToxiproxyContainer toxiproxy;
    private GenericContainer<?> redis;
    private org.testcontainers.kafka.ConfluentKafkaContainer kafka;
    private GenericContainer<?> service;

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

        if (target.needsRedis()) {
            redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
                    .withNetwork(net)
                    .withNetworkAliases("redis")
                    .withExposedPorts(6379)
                    .withLabel("test-run", RUN_ID);
            redis.start();
        }

        if (target.needsKafka()) {
            // 바인드는 자기 별칭(kafka:8667), 광고는 toxiproxy:8667 로 분리한다.
            //  - 광고 주소를 프록시로 둬야 클라이언트가 메타데이터 수신 후에도 프록시를 계속 경유한다.
            //  - 1인자 withListener(host:port) 는 그 host 를 Kafka 컨테이너의 네트워크 별칭으로
            //    추가해 버려서 "toxiproxy" 이름이 충돌한다(실측: DB 트래픽까지 깨져 기동 실패).
            int kafkaPort = Dependency.KAFKA.proxyPort();
            kafka = new org.testcontainers.kafka.ConfluentKafkaContainer(
                    DockerImageName.parse("confluentinc/cp-kafka:7.7.1"))
                    .withNetwork(net)
                    .withNetworkAliases("kafka")
                    .withListener("kafka:" + kafkaPort, () -> "toxiproxy:" + kafkaPort)
                    .withLabel("test-run", RUN_ID);
            kafka.start();
        }

        createProxies();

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
            service.withEnv(target.redisHostKey(), "toxiproxy")
                    .withEnv(target.redisPortKey(), String.valueOf(Dependency.REDIS.proxyPort()));
        }
        if (target.needsKafka()) {
            service.withEnv("SPRING_KAFKA_BOOTSTRAP_SERVERS",
                    "toxiproxy:" + Dependency.KAFKA.proxyPort());
        }
        if (target.needsDiaryStub()) {
            // diary(HTTP) 의존은 이 스택 범위 밖 — 더미로 두고 인프라 경로만 본다.
            service.withEnv("SERVICES_DIARY_URL", "http://localhost:1");
        }

        service.start();
    }

    private void createProxies() {
        try {
            ToxiproxyClient client = new ToxiproxyClient(toxiproxy.getHost(), toxiproxy.getControlPort());
            register(client, Dependency.DB, "db:" + target.dbPort());
            if (target.needsKafka()) {
                register(client, Dependency.KAFKA, "kafka:" + Dependency.KAFKA.proxyPort());
            }
            if (target.needsRedis()) {
                register(client, Dependency.REDIS, "redis:6379");
            }
        } catch (IOException e) {
            throw new IllegalStateException("Toxiproxy 프록시 생성 실패", e);
        }
    }

    private void register(ToxiproxyClient client, Dependency dep, String upstream) throws IOException {
        Proxy proxy = client.createProxy(dep.proxyName(), "0.0.0.0:" + dep.proxyPort(), upstream);
        faults.put(dep, new Faults(proxy, dep));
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
        String base = "jdbc:" + target.jdbcScheme() + "://toxiproxy:"
                + Dependency.DB.proxyPort() + "/" + target.schema();
        return target.db() == DbKind.MYSQL
                ? base + "?allowPublicKeyRetrieval=true&useSSL=false"
                : base;
    }

    /**
     * 서비스 base URI. 컨테이너 재시작 시 Docker 가 호스트 포트를 <b>새로 할당</b>하는데
     * Testcontainers 의 {@code getMappedPort()} 는 기동 시점 값을 캐시한다(실측: restart 후
     * 50782→50974 로 바뀌었으나 캐시는 옛 포트 반환 → 죽은 포트를 계속 찔러 거짓 red 발생).
     * 따라서 매번 Docker 에서 현재 매핑을 조회한다.
     */
    public String baseUri() {
        return "http://" + service.getHost() + ":" + currentMappedPort();
    }

    private int currentMappedPort() {
        try {
            var ports = DockerClientFactory.instance().client()
                    .inspectContainerCmd(service.getContainerId()).exec()
                    .getNetworkSettings().getPorts().getBindings();
            var binding = ports.get(new ExposedPort(target.port()));
            if (binding != null && binding.length > 0 && binding[0].getHostPortSpec() != null) {
                return Integer.parseInt(binding[0].getHostPortSpec());
            }
        } catch (RuntimeException e) {
            // 조회 실패 시 캐시된 값으로 폴백
        }
        return service.getMappedPort(target.port());
    }

    /**
     * 호스트에서 Kafka 브로커에 직접 접속할 부트스트랩 주소. <b>Toxiproxy 를 거치지 않으므로</b>
     * 서비스의 Kafka 링크에 장애를 주입한 상태에서도 테스트는 계속 발행할 수 있다
     * (장애 중 유실 여부와 복구 후 따라잡기를 관측하기 위함).
     */
    public String kafkaBootstrapForHost() {
        if (kafka == null) {
            throw new IllegalStateException(target.name() + " 대상은 Kafka 를 쓰지 않는다");
        }
        return kafka.getBootstrapServers();
    }

    /** 지정 의존성의 네트워크 장애 주입 핸들. 해당 의존성을 쓰지 않는 대상이면 예외. */
    public Faults faults(Dependency dependency) {
        Faults f = faults.get(dependency);
        if (f == null) {
            throw new IllegalArgumentException(
                    target.name() + " 대상은 " + dependency + " 의존성을 쓰지 않는다");
        }
        return f;
    }

    /** DB 장애 핸들(가장 흔한 경로의 축약). */
    public Faults faults() {
        return faults(Dependency.DB);
    }

    /** 서비스 컨테이너 자체에 대한 인스턴스 레벨 장애(프리즈/급사/재기동). */
    public InstanceFaults instanceFaults() {
        return new InstanceFaults(service);
    }

    /** DB 엔진별 SQL 병리 어댑터(직결 커넥션 사용). */
    public SqlFaults sqlFaults() {
        return target.db() == DbKind.POSTGRES
                ? new PgSqlFaults(this::directDbConnection)
                : new MySqlFaults(this::directDbConnection);
    }

    /** DB 프록시 경유 호스트측 커넥션(네트워크 장애 영향 O — 주입 정확성 프로브용). */
    public Connection probeConnection() throws SQLException {
        String url = "jdbc:" + target.jdbcScheme() + "://" + toxiproxy.getHost()
                + ":" + toxiproxy.getMappedPort(Dependency.DB.proxyPort()) + "/" + target.schema()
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
