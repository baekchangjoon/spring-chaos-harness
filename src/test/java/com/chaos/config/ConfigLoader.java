package com.chaos.config;

import com.chaos.injector.FaultKind;
import com.chaos.plan.ScenarioId;
import com.chaos.support.DbKind;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * chaos-harness.yaml 로더. 기본값으로 메우지 않는 엄격 바인딩(REQ-018) 뒤 의미 검증(REQ-019)을 한다.
 * 오류는 모두 파일 경로 + YAML 경로를 담은 {@link ConfigException} 이다.
 */
public final class ConfigLoader {

    private static final YAMLMapper YAML = YAMLMapper.builder()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).build();

    private final Path file;
    private final Map<String, String> env;
    private final Path root;

    private ConfigLoader(Path file, Map<String, String> env, Path root) {
        this.file = file;
        this.env = env;
        this.root = root;
    }

    /** 시스템 속성 chaos.config(없으면 chaos-harness.yaml)를 chaos.root(없으면 user.dir) 기준으로 연다. */
    public static Path resolveDefault() {
        return rootDir().resolve(System.getProperty("chaos.config", "chaos-harness.yaml")).normalize();
    }

    public static Path rootDir() {
        return Path.of(System.getProperty("chaos.root", System.getProperty("user.dir"))).toAbsolutePath().normalize();
    }

    /** 기본 경로·환경변수·루트로 로드한다(테스트·CLI 공통 진입점). */
    public static HarnessConfig loadDefault() {
        return load(resolveDefault(), System.getenv(), rootDir());
    }

    public static HarnessConfig load(Path file, Map<String, String> env, Path root) {
        return new ConfigLoader(file, env, root.toAbsolutePath().normalize()).load();
    }

    /** infraOnly self-test 에 쓸 주입기는 서비스 컨테이너 변수를 참조할 수 없다(REQ-020). */
    public static void validateForInfraOnly(String name, InjectorConfig cfg) {
        if (cfg instanceof CommandInjectorConfig cmd) {
            cmd.faults().forEach((kind, fc) -> fc.ifPresent(c -> {
                for (List<String> argv : argvs(c)) {
                    for (String a : argv) {
                        if (Substitution.tokens(a).contains("chaos.service.container")) {
                            throw new ConfigException(null, "injectors." + name + ".faults." + kind,
                                    "infraOnly 스택에는 서비스가 없어 ${chaos.service.container} 를 쓸 수 없다");
                        }
                    }
                }
            }));
        }
    }

    private static List<List<String>> argvs(FaultCommandConfig c) {
        List<List<String>> l = new ArrayList<>();
        l.add(c.inject());
        l.add(c.recover());
        if (c.verify() != null) {
            l.add(c.verify());
        }
        return l;
    }

    // ------------------------------------------------------------------ load

    private HarnessConfig load() {
        if (!Files.isRegularFile(file)) {
            throw err("", "설정 파일이 없다");
        }
        JsonNode rootNode;
        try {
            rootNode = YAML.readTree(file.toFile());
        } catch (IOException e) {
            throw err("", "YAML 파싱 실패: " + e.getMessage());
        }
        if (rootNode == null || rootNode.isMissingNode() || !rootNode.isObject()) {
            throw err("", "설정 파일이 비었거나 최상위가 매핑이 아니다");
        }
        keys(rootNode, "", "version", "stack", "defaults", "targets", "injectors", "runs");
        int version = reqInt(rootNode, "", "version");

        HarnessConfig.StackConfig stack = new HarnessConfig.StackConfig(HarnessConfig.StackConfig.DEFAULT_TOXIPROXY);
        if (rootNode.has("stack")) {
            JsonNode s = obj(rootNode.get("stack"), "stack");
            keys(s, "stack", "toxiproxyImage");
            stack = new HarnessConfig.StackConfig(optText(s, "stack", "toxiproxyImage", HarnessConfig.StackConfig.DEFAULT_TOXIPROXY));
        }
        HarnessConfig.Defaults defaults = new HarnessConfig.Defaults(15);
        if (rootNode.has("defaults")) {
            JsonNode d = obj(rootNode.get("defaults"), "defaults");
            keys(d, "defaults", "probeTimeoutSeconds");
            defaults = new HarnessConfig.Defaults(optInt(d, "defaults", "probeTimeoutSeconds", 15));
        }

        List<TargetConfig> targets = new ArrayList<>();
        JsonNode tn = arr(req(rootNode, "", "targets"), "targets");
        for (int i = 0; i < tn.size(); i++) {
            targets.add(target(obj(tn.get(i), "targets[" + i + "]"), "targets[" + i + "]"));
        }

        Map<String, InjectorConfig> injectors = new LinkedHashMap<>();
        JsonNode in = obj(req(rootNode, "", "injectors"), "injectors");
        for (Iterator<Map.Entry<String, JsonNode>> it = in.fields(); it.hasNext(); ) {
            var e = it.next();
            String p = "injectors." + e.getKey();
            injectors.put(e.getKey(), injector(obj(e.getValue(), p), p));
        }

        List<RunConfig> runs = new ArrayList<>();
        JsonNode rn = arr(req(rootNode, "", "runs"), "runs");
        for (int i = 0; i < rn.size(); i++) {
            runs.add(run(obj(rn.get(i), "runs[" + i + "]"), "runs[" + i + "]"));
        }

        HarnessConfig cfg = new HarnessConfig(version, stack, defaults, List.copyOf(targets),
                Map.copyOf(injectors), List.copyOf(runs), file, root);
        validate(cfg);
        return cfg;
    }

    private TargetConfig target(JsonNode n, String p) {
        keys(n, p, "name", "image", "port", "profile", "health", "baseline", "stimulus", "db", "env",
                "dependencies", "kafkaChain", "source", "visibility");
        JsonNode db = obj(req(n, p, "db"), p + ".db");
        keys(db, p + ".db", "kind", "schema", "lockTable");
        DbConfig dbc = new DbConfig(
                enumOf(DbKind.class, reqText(db, p + ".db", "kind"), p + ".db.kind", Map.of("mysql", "MYSQL", "postgres", "POSTGRES")),
                reqText(db, p + ".db", "schema"), optText(db, p + ".db", "lockTable", null));

        Map<String, String> envMap = new LinkedHashMap<>();
        if (n.has("env")) {
            JsonNode e = obj(n.get("env"), p + ".env");
            for (Iterator<Map.Entry<String, JsonNode>> it = e.fields(); it.hasNext(); ) {
                var en = it.next();
                envMap.put(en.getKey(), envSubst(text(en.getValue(), p + ".env." + en.getKey()), p + ".env." + en.getKey()));
            }
        }

        Dependencies deps = Dependencies.NONE;
        if (n.has("dependencies")) {
            JsonNode d = obj(n.get("dependencies"), p + ".dependencies");
            keys(d, p + ".dependencies", "kafka", "redis");
            RedisConfig redis = null;
            if (d.has("redis") && !d.get("redis").isNull()) {
                JsonNode r = obj(d.get("redis"), p + ".dependencies.redis");
                keys(r, p + ".dependencies.redis", "hostEnv", "portEnv");
                redis = new RedisConfig(reqText(r, p + ".dependencies.redis", "hostEnv"),
                        reqText(r, p + ".dependencies.redis", "portEnv"));
            }
            deps = new Dependencies(optBool(d, p + ".dependencies", "kafka", false), redis);
        }

        KafkaChainConfig kc = null;
        if (n.has("kafkaChain")) {
            String kp = p + ".kafkaChain";
            JsonNode k = obj(n.get("kafkaChain"), kp);
            keys(k, kp, "topic", "payloadTemplate", "resultPath", "jsonPath");
            String tpl = reqText(k, kp, "payloadTemplate");
            for (String t : tokens(tpl, kp + ".payloadTemplate")) {
                if (!t.startsWith("chaos.") || !Substitution.PAYLOAD_VARS.contains(t.substring(6))) {
                    throw err(kp + ".payloadTemplate", "payloadTemplate 에서 허용되지 않은 변수 ${" + t + "}");
                }
            }
            kc = new KafkaChainConfig(reqText(k, kp, "topic"), tpl, reqText(k, kp, "resultPath"), reqText(k, kp, "jsonPath"));
        }

        SourceConfig src = null;
        if (n.has("source")) {
            String sp = p + ".source";
            JsonNode s = obj(n.get("source"), sp);
            keys(s, sp, "dir", "ref", "build", "jarBuild", "artifact");
            String dir = envSubst(reqText(s, sp, "dir"), sp + ".dir");
            Path dp = Path.of(dir);
            src = new SourceConfig(dp.isAbsolute() ? dp.normalize() : root.resolve(dp).normalize(),
                    optText(s, sp, "ref", null), optText(s, sp, "build", null),
                    optText(s, sp, "jarBuild", null), optText(s, sp, "artifact", null));
            if (src.build() != null && !src.build().equals("docker-build") && !src.usesHarnessDockerfile()) {
                throw err(sp + ".build", "docker-build 또는 dockerfile:<경로> 여야 한다: " + src.build());
            }
        }

        Visibility vis = n.has("visibility")
                ? enumOf(Visibility.class, reqText(n, p, "visibility"), p + ".visibility", Map.of("public", "PUBLIC", "private", "PRIVATE"))
                : Visibility.PUBLIC;

        return new TargetConfig(reqText(n, p, "name"), reqText(n, p, "image"), reqInt(n, p, "port"),
                reqText(n, p, "profile"), reqText(n, p, "health"), reqText(n, p, "baseline"),
                reqText(n, p, "stimulus"), dbc, Map.copyOf(envMap), deps, kc, src, vis);
    }

    private InjectorConfig injector(JsonNode n, String p) {
        String type = reqText(n, p, "type");
        switch (type) {
            case "toxiproxy" -> {
                keys(n, p, "type");
                return new ToxiproxyInjectorConfig();
            }
            case "command" -> {
                keys(n, p, "type", "faults");
                JsonNode f = obj(req(n, p, "faults"), p + ".faults");
                Map<FaultKind, Optional<FaultCommandConfig>> faults = new EnumMap<>(FaultKind.class);
                for (Iterator<Map.Entry<String, JsonNode>> it = f.fields(); it.hasNext(); ) {
                    var e = it.next();
                    String fp = p + ".faults." + e.getKey();
                    FaultKind kind = enumOf(FaultKind.class, e.getKey(), fp, Map.of());
                    if (e.getValue().isTextual()) {
                        if (!"unsupported".equals(e.getValue().asText())) {
                            throw err(fp, "'unsupported' 또는 {inject, recover, …} 여야 한다");
                        }
                        faults.put(kind, Optional.empty());
                    } else {
                        faults.put(kind, Optional.of(faultCommand(obj(e.getValue(), fp), fp)));
                    }
                }
                for (FaultKind k : FaultKind.values()) {
                    if (!faults.containsKey(k)) {
                        throw err(p + ".faults." + k, "command 주입기는 모든 FaultKind 를 명시해야 한다(미지원은 unsupported)");
                    }
                }
                return new CommandInjectorConfig(Map.copyOf(faults));
            }
            default -> throw err(p + ".type", "toxiproxy 또는 command 여야 한다: " + type);
        }
    }

    private FaultCommandConfig faultCommand(JsonNode n, String p) {
        keys(n, p, "inject", "recover", "verify", "verifyExpect", "timeoutSeconds");
        List<String> inject = argv(req(n, p, "inject"), p + ".inject");
        List<String> recover = argv(req(n, p, "recover"), p + ".recover");
        List<String> verify = n.has("verify") ? argv(n.get("verify"), p + ".verify") : null;
        return new FaultCommandConfig(inject, recover, verify, optText(n, p, "verifyExpect", null),
                optInt(n, p, "timeoutSeconds", 30));
    }

    private List<String> argv(JsonNode n, String p) {
        JsonNode a = arr(n, p);
        if (a.isEmpty()) {
            throw err(p, "빈 argv");
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.size(); i++) {
            String s = text(a.get(i), p + "[" + i + "]");
            for (String t : tokens(s, p + "[" + i + "]")) {
                if (t.startsWith("env:")) {
                    throw err(p + "[" + i + "]", "argv 는 ${env:…} 치환이 허용되지 않은 필드다");
                }
                if (!t.startsWith("chaos.") || !Substitution.ARGV_VARS.contains(t.substring(6))) {
                    throw err(p + "[" + i + "]", "정의되지 않았거나 argv 에서 쓸 수 없는 변수 ${" + t + "} (허용: "
                            + Substitution.ARGV_VARS + ")");
                }
            }
            out.add(s);
        }
        return List.copyOf(out);
    }

    private RunConfig run(JsonNode n, String p) {
        keys(n, p, "targets", "injectors", "domains", "scenarios", "wiring");
        List<String> targets = texts(req(n, p, "targets"), p + ".targets");
        List<String> injectors = n.has("injectors") ? texts(n.get("injectors"), p + ".injectors") : null;
        Set<Domain> domains = EnumSet.noneOf(Domain.class);
        JsonNode d = arr(req(n, p, "domains"), p + ".domains");
        for (int i = 0; i < d.size(); i++) {
            domains.add(enumOf(Domain.class, text(d.get(i), p + ".domains[" + i + "]"), p + ".domains[" + i + "]", Map.of()));
        }
        List<ScenarioId> scenarios = null;
        if (n.has("scenarios")) {
            scenarios = new ArrayList<>();
            JsonNode s = arr(n.get("scenarios"), p + ".scenarios");
            for (int i = 0; i < s.size(); i++) {
                String id = text(s.get(i), p + ".scenarios[" + i + "]");
                try {
                    scenarios.add(ScenarioId.fromId(id));
                } catch (IllegalArgumentException e) {
                    throw err(p + ".scenarios[" + i + "]", e.getMessage());
                }
            }
        }
        Map<Domain, Wiring> wiring = new EnumMap<>(Domain.class);
        if (n.has("wiring")) {
            JsonNode w = obj(n.get("wiring"), p + ".wiring");
            for (Iterator<Map.Entry<String, JsonNode>> it = w.fields(); it.hasNext(); ) {
                var e = it.next();
                String wp = p + ".wiring." + e.getKey();
                Domain dom = enumOf(Domain.class, e.getKey(), wp, Map.of());
                Wiring wv = enumOf(Wiring.class, text(e.getValue(), wp), wp, Map.of("direct", "DIRECT", "proxied", "PROXIED"));
                wiring.put(dom, wv);
            }
        }
        return new RunConfig(List.copyOf(targets), injectors == null ? null : List.copyOf(injectors),
                Set.copyOf(domains), scenarios == null ? null : List.copyOf(scenarios), Map.copyOf(wiring));
    }

    // ------------------------------------------------------------- semantic

    private void validate(HarnessConfig cfg) {
        if (cfg.version() != 1) {
            throw err("version", "지원하는 버전은 1 이다: " + cfg.version());
        }
        // 설정의 모든 주입기는 하니스 self-test(서비스 없는 infraOnly 스택)를 돈다(REQ-020)
        cfg.injectors().forEach((name, ic) -> {
            try {
                validateForInfraOnly(name, ic);
            } catch (ConfigException e) {
                throw err(e.yamlPath(), "infraOnly 스택에는 서비스가 없어 ${chaos.service.container} 를 쓸 수 없다");
            }
        });
        Set<String> names = new HashSet<>();
        for (int i = 0; i < cfg.targets().size(); i++) {
            TargetConfig t = cfg.targets().get(i);
            if (!names.add(t.name())) {
                throw err("targets[" + i + "].name", "대상 이름 중복: " + t.name());
            }
            if (t.source() != null && t.source().build() == null) {
                throw err("targets[" + i + "].source.build", "source.dir 가 있으면 build 가 필요하다");
            }
        }
        for (int i = 0; i < cfg.runs().size(); i++) {
            RunConfig r = cfg.runs().get(i);
            String p = "runs[" + i + "]";
            for (int j = 0; j < r.targets().size(); j++) {
                if (!names.contains(r.targets().get(j))) {
                    throw err(p + ".targets[" + j + "]", "정의되지 않은 대상: " + r.targets().get(j));
                }
            }
            for (String tn : r.targets()) {
                TargetConfig t = cfg.target(tn);
                for (Domain d : r.domains()) {
                    if (!t.hasDomain(d)) {
                        throw err(p + ".domains", "대상 " + tn + " 은 " + d + " 의존성이 없다");
                    }
                }
            }
            boolean spi = r.domains().stream().anyMatch(Domain::viaSpi);
            if (spi && (r.injectors() == null || r.injectors().isEmpty())) {
                throw err(p + ".injectors", "DB/KAFKA/REDIS 도메인에는 injectors 가 필요하다");
            }
            if (!spi && r.injectors() != null) {
                throw err(p + ".injectors", "INSTANCE 만 있는 항목에는 injectors 를 지정할 수 없다");
            }
            if (r.injectors() != null) {
                for (int j = 0; j < r.injectors().size(); j++) {
                    if (!cfg.injectors().containsKey(r.injectors().get(j))) {
                        throw err(p + ".injectors[" + j + "]", "정의되지 않은 주입기: " + r.injectors().get(j));
                    }
                }
            }
            if (r.wiring().get(Domain.KAFKA) == Wiring.DIRECT) {
                throw err(p + ".wiring.KAFKA", "KAFKA direct 배선은 지원하지 않는다(광고 리스너 재구성 필요)");
            }
            if (r.injectors() != null) {
                for (var w : r.wiring().entrySet()) {
                    boolean toxi = r.injectors().stream()
                            .anyMatch(n -> cfg.injectors().get(n) instanceof ToxiproxyInjectorConfig);
                    if (w.getValue() == Wiring.DIRECT && toxi) {
                        throw err(p + ".wiring." + w.getKey(),
                                "direct 배선에서는 toxiproxy 주입기가 서비스 트래픽에 닿지 않는다(거짓 pass 방지)");
                    }
                }
            }
            if (r.wiring().containsKey(Domain.INSTANCE)) {
                throw err(p + ".wiring.INSTANCE", "INSTANCE 에는 배선 개념이 없다");
            }
        }
    }

    // --------------------------------------------------------------- helpers

    private ConfigException err(String path, String msg) {
        return new ConfigException(file, path, msg);
    }

    private List<String> tokens(String s, String path) {
        try {
            return Substitution.tokens(s);
        } catch (IllegalArgumentException e) {
            throw err(path, e.getMessage());
        }
    }

    private String envSubst(String s, String path) {
        try {
            return Substitution.env(s, env);
        } catch (IllegalArgumentException e) {
            throw err(path, e.getMessage());
        }
    }

    private static String join(String p, String k) {
        return p.isEmpty() ? k : p + "." + k;
    }

    private void keys(JsonNode n, String p, String... allowed) {
        Set<String> ok = Set.of(allowed);
        for (Iterator<String> it = n.fieldNames(); it.hasNext(); ) {
            String k = it.next();
            if (!ok.contains(k)) {
                throw err(join(p, k), "알 수 없는 키 (허용: " + String.join(", ", allowed) + ")");
            }
        }
    }

    private JsonNode req(JsonNode n, String p, String k) {
        JsonNode v = n.get(k);
        if (v == null || v.isMissingNode()) {
            throw err(join(p, k), "필수 필드 누락");
        }
        if (v.isNull()) {
            throw err(join(p, k), "null 일 수 없다");
        }
        return v;
    }

    private JsonNode obj(JsonNode n, String p) {
        if (n == null || !n.isObject()) {
            throw err(p, "매핑이어야 한다");
        }
        return n;
    }

    private JsonNode arr(JsonNode n, String p) {
        if (n == null || !n.isArray()) {
            throw err(p, "리스트여야 한다");
        }
        return n;
    }

    private String text(JsonNode n, String p) {
        if (n == null || n.isNull() || !n.isValueNode()) {
            throw err(p, "문자열이어야 한다");
        }
        return n.asText();
    }

    private List<String> texts(JsonNode n, String p) {
        JsonNode a = arr(n, p);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.size(); i++) {
            out.add(text(a.get(i), p + "[" + i + "]"));
        }
        return out;
    }

    private String reqText(JsonNode n, String p, String k) {
        return text(req(n, p, k), join(p, k));
    }

    private String optText(JsonNode n, String p, String k, String def) {
        return n.has(k) ? reqText(n, p, k) : def;
    }

    private int reqInt(JsonNode n, String p, String k) {
        JsonNode v = req(n, p, k);
        if (!v.isInt()) {
            throw err(join(p, k), "정수여야 한다");
        }
        return v.asInt();
    }

    private int optInt(JsonNode n, String p, String k, int def) {
        return n.has(k) ? reqInt(n, p, k) : def;
    }

    private boolean optBool(JsonNode n, String p, String k, boolean def) {
        if (!n.has(k)) {
            return def;
        }
        JsonNode v = req(n, p, k);
        if (!v.isBoolean()) {
            throw err(join(p, k), "true/false 여야 한다");
        }
        return v.asBoolean();
    }

    private <E extends Enum<E>> E enumOf(Class<E> type, String raw, String p, Map<String, String> aliases) {
        String name = aliases.getOrDefault(raw, raw);
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException e) {
            List<String> allowed = aliases.isEmpty()
                    ? java.util.Arrays.stream(type.getEnumConstants()).map(Enum::name).toList()
                    : List.copyOf(aliases.keySet());
            throw err(p, "허용값 밖: " + raw + " (허용: " + allowed + ")");
        }
    }
}
