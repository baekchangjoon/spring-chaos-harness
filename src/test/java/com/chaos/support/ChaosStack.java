package com.chaos.support;

import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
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
 * <p>서비스의 DB 연결은 Toxiproxy 프록시(:8666)를 경유하도록 SPRING_DATASOURCE_URL을
 * 오버라이드한다. 호스트측 {@link #probeConnection()}도 동일 프록시를 경유하므로 네트워크
 * 장애의 영향을 받고, {@link #directDbConnection()}은 DB에 직결해 SQL 병리/시드에 쓴다.
 */
public class ChaosStack implements AutoCloseable {

    /** 누수 검증용 고유 라벨(REQ-013). */
    public static final String RUN_ID = "chaos-" + Long.toHexString(ProcessHandle.current().pid());

    private static final int PROXY_PORT = 8666;

    private final ChaosTarget target;
    private final Network net = Network.newNetwork();

    private GenericContainer<?> db;
    private ToxiproxyContainer toxiproxy;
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
        db = newDbContainer()
                .withNetwork(net)
                .withNetworkAliases("db")
                .withLabel("test-run", RUN_ID);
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
                .withEnv("SPRING_PROFILES_ACTIVE", "docker")
                .withEnv("SPRING_DATASOURCE_URL",
                        "jdbc:" + target.jdbcScheme() + "://toxiproxy:" + PROXY_PORT + "/" + target.schema())
                .withEnv("SPRING_DATASOURCE_USERNAME", target.dbUser())
                .withEnv("SPRING_DATASOURCE_PASSWORD", target.dbPassword())
                .withExposedPorts(target.port())
                .waitingFor(Wait.forHttp(target.healthPath())
                        .forPort(target.port())
                        .forStatusCode(200)
                        .withStartupTimeout(Duration.ofMinutes(3)));

        if (target.needsKafka()) {
            // Phase 0(Spike A): Kafka health 비활성으로 DB 경로를 우선 검증한다.
            // 백그라운드 Kafka 리스너 재연결 로그 노이즈는 남지만 HTTP/DB 경로에는 영향 없음.
            service.withEnv("MANAGEMENT_HEALTH_KAFKA_ENABLED", "false")
                    .withEnv("SPRING_KAFKA_BOOTSTRAP_SERVERS", "kafka:29092");
        }

        service.start();
    }

    private GenericContainer<?> newDbContainer() {
        if (target.db() == DbKind.POSTGRES) {
            return new PostgreSQLContainer<>(DockerImageName.parse("postgres:18.1"))
                    .withDatabaseName(target.schema())
                    .withUsername(target.dbUser())
                    .withPassword(target.dbPassword());
        }
        return new MySQLContainer<>(DockerImageName.parse("mysql:9.5"))
                .withDatabaseName(target.schema())
                .withUsername(target.dbUser())
                .withPassword(target.dbPassword());
    }

    public String baseUri() {
        return "http://" + service.getHost() + ":" + service.getMappedPort(target.port());
    }

    public Faults faults() {
        return faults;
    }

    /** 프록시 경유 호스트측 커넥션(네트워크 장애의 영향을 받음 — 주입 정확성 프로브용). */
    public Connection probeConnection() throws SQLException {
        String url = "jdbc:" + target.jdbcScheme() + "://" + toxiproxy.getHost()
                + ":" + toxiproxy.getMappedPort(PROXY_PORT) + "/" + target.schema();
        return DriverManager.getConnection(url, target.dbUser(), target.dbPassword());
    }

    /** DB 직결 호스트측 커넥션(네트워크 장애 무관 — SQL 병리/시드용). */
    public Connection directDbConnection() throws SQLException {
        String url = "jdbc:" + target.jdbcScheme() + "://" + db.getHost()
                + ":" + db.getMappedPort(target.dbPort()) + "/" + target.schema();
        return DriverManager.getConnection(url, target.dbUser(), target.dbPassword());
    }

    @Override
    public void close() {
        if (service != null) service.stop();
        if (toxiproxy != null) toxiproxy.stop();
        if (db != null) db.stop();
        net.close();
    }
}
