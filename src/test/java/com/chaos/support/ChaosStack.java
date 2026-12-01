package com.chaos.support;

import com.chaos.config.ConfigLoader;
import com.chaos.config.RedisConfig;
import com.chaos.config.TargetConfig;
import com.chaos.config.Wiring;
import com.chaos.injector.FaultInjector;
import com.chaos.injector.StackContext;
import com.chaos.injector.StackSpec;
import com.chaos.report.RunContext;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.ExposedPort;
import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.ToxiproxyContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * 대상 1개(또는 서비스 없는 인프라 전용)의 DB·Toxiproxy·Kafka·Redis·서비스를 기동·배선한다.
 *
 * <p><b>배선은 스택 소유다</b>(설계 5.3): Toxiproxy 컨테이너와 의존성별 프록시는 주입기와 무관하게
 * 항상 만들어지고, 서비스는 기본적으로 프록시를 경유한다(proxied). 설정의 {@code wiring: direct}
 * 이면 그 의존성만 서비스가 직결한다. 주입기는 {@link FaultInjector#customize} 로 기동 전에
 * 기여하고 {@link FaultInjector#onStackStarted} 로 컨텍스트를 받는다.
 *
 * <p>Kafka 는 브로커가 광고하는 주소로 클라이언트가 재접속하므로 toxiproxy 주소를 광고한다.
 * {@link #probeConnection()} 은 DB 프록시 경유(타임아웃 포함), {@link #directDbConnection()} 은 직결이다.
 */
public class ChaosStack implements AutoCloseable {

    /** 누수 검증·산출물 공용 실행 ID(REQ-013/049). */
    public static final String RUN_ID = RunContext.current().runId();

    private final TargetConfig target; // null = infraOnly
    private final DbKind dbKind;
    private final String schema;
    private final Map<Dependency, Wiring> wiring;
    private final FaultInjector injector; // null = 주입기 없음(INSTANCE·SQL self-test)
    // 네트워크에도 test-run 라벨을 붙여 누수 점검 범위에 넣는다(REQ-049).
    private final Network net = Network.builder()
            .createNetworkCmdModifier(cmd -> cmd.withLabels(Map.of("test-run", RUN_ID))).build();
    private final Map<Dependency, Proxy> proxies = new EnumMap<>(Dependency.class);
    private final Map<String, GenericContainer<?>> extras = new LinkedHashMap<>();

    private JdbcDatabaseContainer<?> db;
    private ToxiproxyContainer toxiproxy;
    private GenericContainer<?> redis;
    private org.testcontainers.kafka.ConfluentKafkaContainer kafka;
    private GenericContainer<?> service;
    private final String stackId = StackVars.newStackId(RUN_ID);
    private String serviceVariant; // 주입기가 요구한 변형(REQ-068). null = 기본 이미지
    private boolean strictImages = com.chaos.image.ImageFreshness.strictFromSystem();
    private com.chaos.image.StrictImageGate.Freshness freshness; // null = 실제 검사

    /** Pumba 가 대상 netns 에 띄우는 tc 보조 이미지(스윕 대상, REQ-073). tools.lock 이 출처다. */
    public static String pumbaTcImage() {
        return com.chaos.tools.ToolsLock.pumbaTcImage(ConfigLoader.rootDir());
    }

    private ChaosStack(TargetConfig target, DbKind dbKind, String schema, Map<Dependency, Wiring> wiring,
                       FaultInjector injector) {
        this.target = target;
        this.dbKind = dbKind;
        this.schema = schema;
        this.wiring = new EnumMap<>(Dependency.class);
        this.wiring.putAll(wiring);
        this.injector = injector;
    }

    /** 설정 대상 스택. wiring 에 없는 의존성은 proxied. */
    public static ChaosStack forTarget(TargetConfig t, Map<Dependency, Wiring> wiring, FaultInjector injector) {
        return new ChaosStack(t, t.db().kind(), t.db().schema(), wiring, injector);
    }

    /** 서비스 없이 DB + 프록시만(하니스 self-test 용). 스키마는 chaos. */
    public static ChaosStack infraOnly(DbKind kind, FaultInjector injector) {
        return new ChaosStack(null, kind, "chaos", Map.of(), injector);
    }

    public Wiring wiring(Dependency dep) {
        return wiring.getOrDefault(dep, Wiring.PROXIED);
    }

    private boolean uses(Dependency dep) {
        return switch (dep) {
            case DB -> true;
            case KAFKA -> target != null && target.dependencies().kafka();
            case REDIS -> target != null && target.dependencies().redis() != null;
            case SERVICE -> false; // 서비스 자신 — 의존성 훅·프록시 대상이 아니다
        };
    }

    /** 테스트용: 노후 게이트의 strict 여부와 검사 함수를 바꾼다. */
    public ChaosStack withImageGate(boolean strict, com.chaos.image.StrictImageGate.Freshness f) {
        this.strictImages = strict;
        this.freshness = f;
        return this;
    }

    /** DB 컨테이너를 띄웠는가(게이트가 기동 전에 막는지 확인용). */
    public boolean dbStarted() {
        return db != null;
    }

    public String stackId() {
        return stackId;
    }

    public void start() {
        // 변형 이미지는 customize 에서 정해지므로 게이트용으로 미리 기여를 모은다(실제 기여는 아래에서 다시 받는다)
        if (target != null) {
            SpecImpl probe = new SpecImpl();
            if (injector != null) {
                injector.customize(probe);
            }
            com.chaos.image.StrictImageGate.check(target, probe.variant, ConfigLoader.rootDir(), strictImages, freshness);
        }
        recordRunId();
        registerHelperSweepHook();
        db = newDbContainer();
        db.withNetwork(net).withNetworkAliases(StackWiring.alias(Dependency.DB)).withLabel("test-run", RUN_ID);
        db.start();

        String toxiImage = ConfigLoader.loadDefault().stack().toxiproxyImage();
        toxiproxy = new ToxiproxyContainer(DockerImageName.parse(toxiImage)
                .asCompatibleSubstituteFor("ghcr.io/shopify/toxiproxy"))
                .withNetwork(net).withNetworkAliases("toxiproxy").withLabel("test-run", RUN_ID);
        toxiproxy.start();

        if (uses(Dependency.REDIS)) {
            redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
                    .withNetwork(net).withNetworkAliases("redis").withExposedPorts(6379)
                    .withLabel("test-run", RUN_ID);
            redis.start();
        }
        if (uses(Dependency.KAFKA)) {
            // 바인드는 자기 별칭(kafka:8667), 광고는 toxiproxy:8667 — 클라이언트가 계속 프록시를 경유.
            int kafkaPort = StackWiring.proxyPort(Dependency.KAFKA);
            kafka = new org.testcontainers.kafka.ConfluentKafkaContainer(
                    DockerImageName.parse("confluentinc/cp-kafka:7.7.1"))
                    .withNetwork(net).withNetworkAliases("kafka")
                    .withListener("kafka:" + kafkaPort, () -> "toxiproxy:" + kafkaPort)
                    .withLabel("test-run", RUN_ID);
            kafka.start();
        }

        SpecImpl spec = new SpecImpl();
        if (injector != null) {
            injector.customize(spec);
            RunContext.current().recordInjectorMeta(injector.name(), new com.chaos.report.InjectorMeta(
                    injector.injectionPoint(), List.copyOf(spec.caps), List.copyOf(spec.containers.keySet()),
                    List.copyOf(spec.env.keySet()), injector.unit(), injector.verifyMode().yaml()));
        }
        for (var e : spec.containers.entrySet()) {
            GenericContainer<?> c = e.getValue().withNetwork(net).withNetworkAliases(e.getKey()).withLabel("test-run", RUN_ID);
            extras.put(e.getKey(), c);
            c.start();
        }

        createProxies();

        if (target != null) {
            service = newServiceContainer(spec);
            service.start();
        }
        if (injector != null) {
            injector.onStackStarted(context());
        }
    }

    /** 대상 env 뒤에 주입기 기여 env 를 적용하고 ${chaos.target.profile} 을 치환한다(REQ-069). */
    public static Map<String, String> serviceEnvFor(TargetConfig t, Map<String, String> contributed) {
        return ServiceEnv.compute(t.env(), t.profile(), new com.chaos.config.ServiceContribution(null, contributed));
    }

    /** 실제로 띄우는 서비스 이미지 이름(변형이면 -&lt;variant&gt;). */
    public String serviceImage() {
        return serviceVariant == null ? target.image() : VariantImages.resolve(target.image(), serviceVariant);
    }

    private GenericContainer<?> newServiceContainer(SpecImpl spec) {
        serviceVariant = spec.variant;
        GenericContainer<?> s = new GenericContainer<>(DockerImageName.parse(serviceImage()))
                .withNetwork(net)
                .withNetworkAliases("service")
                .withLabel("test-run", RUN_ID)
                .withLogConsumer(new org.testcontainers.containers.output.Slf4jLogConsumer(
                        org.slf4j.LoggerFactory.getLogger("svc." + target.name())))
                .withEnv("SPRING_PROFILES_ACTIVE", target.profile())
                .withEnv("SPRING_DATASOURCE_URL", serviceJdbcUrl())
                .withEnv("SPRING_DATASOURCE_USERNAME", db.getUsername())
                .withEnv("SPRING_DATASOURCE_PASSWORD", db.getPassword())
                .withExposedPorts(target.port())
                .waitingFor(Wait.forHttp(target.health()).forPort(target.port()).forStatusCode(200)
                        .withStartupTimeout(Duration.ofMinutes(3)));
        RedisConfig r = target.dependencies().redis();
        if (r != null) {
            boolean direct = wiring(Dependency.REDIS) == Wiring.DIRECT;
            s.withEnv(r.hostEnv(), direct ? "redis" : "toxiproxy")
                    .withEnv(r.portEnv(), String.valueOf(direct ? 6379 : StackWiring.proxyPort(Dependency.REDIS)));
        }
        if (target.dependencies().kafka()) {
            s.withEnv("SPRING_KAFKA_BOOTSTRAP_SERVERS", "toxiproxy:" + StackWiring.proxyPort(Dependency.KAFKA));
        }
        serviceEnvFor(target, spec.env).forEach(s::withEnv);
        spec.binds.forEach((h, c) -> s.withFileSystemBind(h, c, BindMode.READ_WRITE));
        if (!spec.caps.isEmpty()) {
            s.withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                    .withCapAdd(spec.caps.stream().map(Capability::valueOf).toArray(Capability[]::new)));
        }
        return s;
    }

    private void createProxies() {
        try {
            ToxiproxyClient client = new ToxiproxyClient(toxiproxy.getHost(), toxiproxy.getControlPort());
            register(client, Dependency.DB, "db:" + dbPort());
            if (uses(Dependency.KAFKA)) {
                register(client, Dependency.KAFKA, "kafka:" + StackWiring.proxyPort(Dependency.KAFKA));
            }
            if (uses(Dependency.REDIS)) {
                register(client, Dependency.REDIS, "redis:6379");
            }
        } catch (IOException e) {
            throw new IllegalStateException("Toxiproxy 프록시 생성 실패", e);
        }
    }

    private void register(ToxiproxyClient client, Dependency dep, String upstream) throws IOException {
        proxies.put(dep, client.createProxy(StackWiring.proxyName(dep), "0.0.0.0:" + StackWiring.proxyPort(dep), upstream));
    }

    private JdbcDatabaseContainer<?> newDbContainer() {
        if (dbKind == DbKind.POSTGRES) {
            return new PostgreSQLContainer<>(DockerImageName.parse("postgres:18.1")).withDatabaseName(schema);
        }
        // mysql:9.5 는 데이터 디렉터리 초기화 실패가 관측되어 8.0 을 쓴다.
        return new MySQLContainer<>(DockerImageName.parse("mysql:8.0")).withDatabaseName(schema);
    }

    private int dbPort() {
        return dbKind == DbKind.POSTGRES ? 5432 : 3306;
    }

    private String scheme() {
        return dbKind == DbKind.POSTGRES ? "postgresql" : "mysql";
    }

    private String mysqlParams() {
        return dbKind == DbKind.MYSQL ? "?allowPublicKeyRetrieval=true&useSSL=false" : "";
    }

    private String serviceJdbcUrl() {
        String hostPort = wiring(Dependency.DB) == Wiring.DIRECT
                ? "db:" + dbPort()
                : "toxiproxy:" + StackWiring.proxyPort(Dependency.DB);
        return "jdbc:" + scheme() + "://" + hostPort + "/" + schema + mysqlParams();
    }

    private static final java.util.concurrent.atomic.AtomicBoolean HOOK = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * 강제 종료(Ctrl-C/SIGTERM) 경로에서도 이 실행의 도구 보조 컨테이너를 지운다(REQ-073). 스택을 처음 띄울 때 1회만
     * 등록한다 — Docker 를 쓰지 않는 JVM(verifyReport 등)에서는 등록하지 않는다.
     */
    static void registerHelperSweepHook() {
        if (HOOK.compareAndSet(false, true)) {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> HelperSweeper.sweepRunHelpers(RUN_ID),
                    "chaos-helper-sweep"));
        }
    }

    /** 실행 ID 를 build/chaos/run-ids.txt 에 남긴다(누수 점검 범위, 계획 개정 1 I13). */
    private static synchronized void recordRunId() {
        Path f = RunContext.buildChaosDir().resolve("run-ids.txt");
        try {
            Files.createDirectories(f.getParent());
            List<String> ids = Files.exists(f) ? Files.readAllLines(f) : List.of();
            if (!ids.contains(RUN_ID)) {
                Files.writeString(f, RUN_ID + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * 서비스 base URI. 재시작 시 Docker 가 호스트 포트를 새로 할당하는데 getMappedPort() 는 기동 시점 값을
     * 캐시하므로(실측) 매번 현재 매핑을 조회한다.
     */
    public String baseUri() {
        requireService();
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

    private void requireService() {
        if (service == null) {
            throw new IllegalStateException("infraOnly 스택에는 서비스가 없다");
        }
    }

    /** 호스트에서 Kafka 에 직결하는 부트스트랩(프록시 미경유 — 링크 장애 중에도 발행 가능). */
    public String kafkaBootstrapForHost() {
        if (kafka == null) {
            throw new IllegalStateException("이 대상은 Kafka 를 쓰지 않는다");
        }
        return kafka.getBootstrapServers();
    }

    public FaultInjector injector() {
        return injector;
    }

    public InstanceFaults instanceFaults() {
        requireService();
        return new InstanceFaults(service);
    }

    public SqlFaults sqlFaults() {
        return dbKind == DbKind.POSTGRES
                ? new PgSqlFaults(this::directDbConnection)
                : new MySqlFaults(this::directDbConnection);
    }

    /** DB 프록시 경유 호스트측 커넥션. 블랙홀에서도 유한 시간에 끝나도록 엔진별 타임아웃을 둔다(REQ-054). */
    public Connection probeConnection() throws SQLException {
        String timeouts = dbKind == DbKind.MYSQL
                ? "&connectTimeout=3000&socketTimeout=3000"
                : "?connectTimeout=3&socketTimeout=3";
        String url = "jdbc:" + scheme() + "://" + toxiproxy.getHost()
                + ":" + toxiproxy.getMappedPort(StackWiring.proxyPort(Dependency.DB)) + "/" + schema
                + mysqlParams() + timeouts;
        return DriverManager.getConnection(url, db.getUsername(), db.getPassword());
    }

    /** DB 직결 호스트측 커넥션(SQL 병리/시드용). */
    public Connection directDbConnection() throws SQLException {
        String url = "jdbc:" + scheme() + "://" + db.getHost() + ":" + db.getMappedPort(dbPort()) + "/" + schema
                + mysqlParams();
        return DriverManager.getConnection(url, db.getUsername(), db.getPassword());
    }

    public TargetConfig targetConfig() {
        return target;
    }

    /** 서비스 이미지 ID(셀 출처). 서비스가 없으면 "none". */
    public String serviceImageId() {
        if (service == null) {
            return "none";
        }
        return DockerClientFactory.instance().client().inspectContainerCmd(service.getContainerId()).exec().getImageId();
    }

    /**
     * 장애 대상별 argv 변수(컨테이너 없이 계산). SERVICE 는 dep.* 없이 service.*·run.id·stack.id 만 준다
     * (3단계 설계 5.1, REQ-108).
     */
    static Map<String, String> varsFor(Dependency dep, String depContainerId, int depPort, String serviceContainerId,
                                       Integer servicePort, String runId, String stackId) {
        if (dep == Dependency.SERVICE) {
            return StackVars.computeService(serviceContainerId, servicePort, runId, stackId);
        }
        return StackVars.compute(depContainerId, StackWiring.alias(dep), depPort, serviceContainerId, servicePort,
                runId, stackId);
    }

    /** 위 변수에 스택 범위 {@code db.kind}(mysql|postgres)를 더한다(REQ-110). */
    static Map<String, String> varsFor(Dependency dep, String depContainerId, int depPort, String serviceContainerId,
                                       Integer servicePort, String runId, String stackId, DbKind dbKind) {
        Map<String, String> v = new HashMap<>(varsFor(dep, depContainerId, depPort, serviceContainerId, servicePort,
                runId, stackId));
        v.put("db.kind", StackVars.dbKind(dbKind));
        return v;
    }

    public StackContext context() {
        return new StackContext() {
            @Override
            public String containerId(String role) {
                GenericContainer<?> c = switch (role) {
                    case "service" -> service;
                    case "db" -> db;
                    case "kafka" -> kafka;
                    case "redis" -> redis;
                    default -> extras.get(role);
                };
                if (c == null) {
                    throw new IllegalArgumentException("스택에 없는 역할: " + role);
                }
                return c.getContainerId();
            }

            @Override
            public Optional<Proxy> proxy(Dependency dep) {
                return Optional.ofNullable(proxies.get(dep));
            }

            @Override
            public Wiring wiring(Dependency dep) {
                return ChaosStack.this.wiring(dep);
            }

            @Override
            public Network network() {
                return net;
            }

            @Override
            public String runId() {
                return RUN_ID;
            }

            @Override
            public Map<String, String> vars(Dependency dep) {
                int depPort = switch (dep) {
                    case DB -> dbPort();
                    case KAFKA -> StackWiring.proxyPort(Dependency.KAFKA);
                    case REDIS -> 6379;
                    case SERVICE -> 0;
                };
                String depId = dep == Dependency.SERVICE ? null : containerId(StackWiring.alias(dep));
                return varsFor(dep, depId, depPort, service == null ? null : service.getContainerId(),
                        service == null ? null : target.port(), RUN_ID, stackId, dbKind);
            }

            @Override
            public java.util.Set<Dependency> dependencies() {
                java.util.Set<Dependency> s = java.util.EnumSet.noneOf(Dependency.class);
                for (Dependency d : Dependency.values()) {
                    if (uses(d)) {
                        s.add(d);
                    }
                }
                return s;
            }

            @Override
            public String stackId() {
                return stackId;
            }

            @Override
            public String targetName() {
                return target == null ? null : target.name();
            }
        };
    }

    /**
     * 모든 종료 경로에서 전량 teardown(REQ-013). 하나가 실패해도 나머지를 정리하고 예외는 suppressed 로 묶는다.
     */
    @Override
    public void close() {
        RuntimeException failures = null;
        // ① 주입기 close(cleanup 훅) → ② 스택 컨테이너 ID 수집 → ③④ 보조 컨테이너 스윕 → ⑤ 나머지(설계 6.3)
        if (injector != null) {
            try {
                injector.close();
            } catch (Exception e) {
                failures = new IllegalStateException("스택 teardown 중 오류 발생");
                failures.addSuppressed(e);
            }
        }
        List<String> ids = new ArrayList<>();
        for (GenericContainer<?> c : java.util.Arrays.asList(service, db, redis, kafka, toxiproxy)) {
            if (c != null && c.getContainerId() != null) {
                ids.add(c.getContainerId());
            }
        }
        try {
            if (db != null) {
                HelperSweeper.sweep(stackId, ids, pumbaTcImage());
            }
        } catch (RuntimeException e) {
            if (failures == null) {
                failures = new IllegalStateException("스택 teardown 중 오류 발생");
            }
            failures.addSuppressed(e);
        }
        List<AutoCloseable> order = new ArrayList<>();
        order.add(service);
        order.addAll(extras.values());
        order.addAll(java.util.Arrays.asList(kafka, redis, toxiproxy, db, net));
        for (AutoCloseable resource : order) {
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

    private final class SpecImpl implements StackSpec {
        final Map<String, GenericContainer<?>> containers = new LinkedHashMap<>();
        final Map<String, String> env = new LinkedHashMap<>();
        final List<String> caps = new ArrayList<>();
        final Map<String, String> binds = new LinkedHashMap<>();

        @Override
        public void addContainer(GenericContainer<?> container, String alias) {
            containers.put(alias, container);
        }

        @Override
        public void serviceEnv(String key, String value) {
            env.put(key, value);
        }

        @Override
        public void serviceCapAdd(String capability) {
            caps.add(capability);
        }

        @Override
        public void serviceBind(String hostPath, String containerPath) {
            binds.put(hostPath, containerPath);
        }

        @Override
        public Wiring wiring(Dependency dep) {
            return ChaosStack.this.wiring(dep);
        }

        String variant;

        @Override
        public void serviceImageVariant(String name) {
            if (variant != null && !variant.equals(name)) {
                throw new IllegalStateException("서비스 변형 충돌: " + variant + " vs " + name);
            }
            variant = name;
        }
    }
}
