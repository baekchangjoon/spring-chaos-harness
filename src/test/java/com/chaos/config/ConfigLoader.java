package com.chaos.config;

import com.chaos.injector.FaultKind;
import com.chaos.injector.InjectionPoint;
import com.chaos.injector.VerifyMode;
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

    /**
     * infraOnly self-test 에 쓸 주입기(selfTest: infra)는 서비스 변수(service.container, service.port)를 참조할 수
     * 없다(REQ-020, 2단계 개정 REQ-067). selfTest: service 주입기는 검사하지 않는다.
     */
    public static void validateForInfraOnly(String name, InjectorConfig cfg) {
        if (cfg instanceof CommandInjectorConfig cmd && cmd.selfTest() == SelfTestMode.INFRA) {
            Map<String, List<String>> all = new LinkedHashMap<>();
            cmd.faults().forEach((kind, fc) -> fc.ifPresent(c -> argvs(c).forEach((f, argv) ->
                    all.put("injectors." + name + ".faults." + kind + "." + f, argv))));
            if (cmd.prepare() != null) {
                all.put("injectors." + name + ".prepare.argv", cmd.prepare().argv());
            }
            if (cmd.cleanup() != null) {
                all.put("injectors." + name + ".cleanup.argv", cmd.cleanup().argv());
            }
            all.forEach((path, argv) -> {
                for (int i = 0; i < argv.size(); i++) {
                    for (String t : Substitution.tokens(argv.get(i))) {
                        if (t.startsWith("chaos.") && Substitution.SERVICE_VARS.contains(t.substring(6))) {
                            throw new ConfigException(null, path + "[" + i + "]",
                                    "selfTest: infra 주입기는 서비스가 없는 스택에서 검증되므로 ${" + t
                                            + "} 를 쓸 수 없다(selfTest: service 로 지정)");
                        }
                    }
                }
            });
        }
    }

    private static Map<String, List<String>> argvs(FaultCommandConfig c) {
        Map<String, List<String>> l = new LinkedHashMap<>();
        l.put("inject", c.inject());
        l.put("recover", c.recover());
        if (c.verify() != null) {
            l.put("verify", c.verify());
        }
        if (c.verifyCleanCommand() != null) {
            l.put("verifyCleanCommand", c.verifyCleanCommand());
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
        keys(rootNode, "", "version", "stack", "defaults", "targets", "injectors", "runs", "report");
        int version = reqInt(rootNode, "", "version");

        HarnessConfig.StackConfig stack = new HarnessConfig.StackConfig(HarnessConfig.StackConfig.DEFAULT_TOXIPROXY);
        if (rootNode.has("stack")) {
            JsonNode s = obj(rootNode.get("stack"), "stack");
            keys(s, "stack", "toxiproxyImage");
            stack = new HarnessConfig.StackConfig(optLit(s, "stack", "toxiproxyImage", HarnessConfig.StackConfig.DEFAULT_TOXIPROXY));
        }
        HarnessConfig.Defaults defaults = new HarnessConfig.Defaults(15);
        if (rootNode.has("defaults")) {
            JsonNode d = obj(rootNode.get("defaults"), "defaults");
            keys(d, "defaults", "probeTimeoutSeconds");
            int probeTimeout = optInt(d, "defaults", "probeTimeoutSeconds", HarnessConfig.Defaults.DEFAULT_PROBE_TIMEOUT);
            if (probeTimeout < 1) {
                throw new ConfigException(null, "defaults.probeTimeoutSeconds", "1 이상이어야 한다: " + probeTimeout);
            }
            defaults = new HarnessConfig.Defaults(probeTimeout);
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

        ReportConfig report = ReportConfig.DEFAULT;
        if (rootNode.has("report")) {
            JsonNode r = obj(rootNode.get("report"), "report");
            keys(r, "report", "cellStore", "gapReport", "keepJournals");
            report = new ReportConfig(optLit(r, "report", "cellStore", ReportConfig.GAP_STORE),
                    optBool(r, "report", "gapReport", true), optBool(r, "report", "keepJournals", false));
        }

        HarnessConfig cfg = new HarnessConfig(version, stack, defaults, List.copyOf(targets),
                Map.copyOf(injectors), List.copyOf(runs), file, root, report);
        validate(cfg);
        return cfg;
    }

    private TargetConfig target(JsonNode n, String p) {
        keys(n, p, "name", "image", "port", "profile", "health", "baseline", "stimulus", "db", "env",
                "dependencies", "kafkaChain", "source", "visibility", "variants");
        JsonNode db = obj(req(n, p, "db"), p + ".db");
        keys(db, p + ".db", "kind", "schema", "lockTable");
        DbConfig dbc = new DbConfig(
                enumOf(DbKind.class, reqText(db, p + ".db", "kind"), p + ".db.kind", Map.of("mysql", "MYSQL", "postgres", "POSTGRES")),
                reqLit(db, p + ".db", "schema"), optLit(db, p + ".db", "lockTable", null));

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
                redis = new RedisConfig(reqLit(r, p + ".dependencies.redis", "hostEnv"),
                        reqLit(r, p + ".dependencies.redis", "portEnv"));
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
            kc = new KafkaChainConfig(reqLit(k, kp, "topic"), tpl, reqLit(k, kp, "resultPath"), reqLit(k, kp, "jsonPath"));
        }

        SourceConfig src = null;
        if (n.has("source")) {
            String sp = p + ".source";
            JsonNode s = obj(n.get("source"), sp);
            keys(s, sp, "dir", "ref", "build", "jarBuild", "artifact");
            String dir = envSubst(reqText(s, sp, "dir"), sp + ".dir");
            Path dp = Path.of(dir);
            src = new SourceConfig(dp.isAbsolute() ? dp.normalize() : root.resolve(dp).normalize(),
                    optLit(s, sp, "ref", null), optLit(s, sp, "build", null),
                    optLit(s, sp, "jarBuild", null), optLit(s, sp, "artifact", null));
            if (src.build() != null && !src.build().equals("docker-build") && !src.usesHarnessDockerfile()) {
                throw err(sp + ".build", "docker-build 또는 dockerfile:<경로> 여야 한다: " + src.build());
            }
        }

        Visibility vis = n.has("visibility")
                ? enumOf(Visibility.class, reqText(n, p, "visibility"), p + ".visibility", Map.of("public", "PUBLIC", "private", "PRIVATE"))
                : Visibility.PUBLIC;

        Map<String, VariantConfig> variants = new LinkedHashMap<>();
        if (n.has("variants")) {
            JsonNode vn = obj(n.get("variants"), p + ".variants");
            for (Iterator<Map.Entry<String, JsonNode>> it = vn.fields(); it.hasNext(); ) {
                var e = it.next();
                String vp = p + ".variants." + e.getKey();
                JsonNode v = obj(e.getValue(), vp);
                keys(v, vp, "dockerfile");
                variants.put(e.getKey(), new VariantConfig(reqLit(v, vp, "dockerfile")));
            }
        }

        return new TargetConfig(reqLit(n, p, "name"), reqLit(n, p, "image"), reqInt(n, p, "port"),
                reqLit(n, p, "profile"), reqLit(n, p, "health"), reqLit(n, p, "baseline"),
                reqLit(n, p, "stimulus"), dbc, Map.copyOf(envMap), deps, kc, src, vis, Map.copyOf(variants));
    }

    private InjectorConfig injector(JsonNode n, String p) {
        String type = reqText(n, p, "type");
        switch (type) {
            case "toxiproxy" -> {
                keys(n, p, "type");
                return new ToxiproxyInjectorConfig();
            }
            case "command" -> {
                keys(n, p, "type", "faults", "injectionPoint", "unit", "verifyMode", "selfTest", "selfTestTarget",
                        "hookTimeoutSeconds", "service", "prepare", "cleanup", "tool", "toolVersion");
                InjectionPoint point = enumOf(InjectionPoint.class, reqText(n, p, "injectionPoint"),
                        p + ".injectionPoint", Map.of());
                String unit = reqLit(n, p, "unit");
                String vmRaw = reqText(n, p, "verifyMode");
                VerifyMode vm = VerifyMode.fromYaml(vmRaw);
                if (vm == null) {
                    throw err(p + ".verifyMode", "허용값 밖: " + vmRaw + " (허용: [independent, self-reported])");
                }
                SelfTestMode st = n.has("selfTest")
                        ? enumOf(SelfTestMode.class, reqText(n, p, "selfTest"), p + ".selfTest",
                        Map.of("infra", "INFRA", "service", "SERVICE", "resource", "RESOURCE"))
                        : SelfTestMode.INFRA;
                ServiceContribution svc = null;
                if (n.has("service")) {
                    String sp = p + ".service";
                    JsonNode sn = obj(n.get("service"), sp);
                    keys(sn, sp, "imageVariant", "env");
                    Map<String, String> senv = new LinkedHashMap<>();
                    if (sn.has("env")) {
                        JsonNode en = obj(sn.get("env"), sp + ".env");
                        for (Iterator<Map.Entry<String, JsonNode>> it = en.fields(); it.hasNext(); ) {
                            var e = it.next();
                            String ep = sp + ".env." + e.getKey();
                            String v = text(e.getValue(), ep);
                            for (String t : tokens(v, ep)) {
                                if (!t.startsWith("chaos.") || !Substitution.ENV_VARS.contains(t.substring(6))) {
                                    throw err(ep, "service.env 에서 쓸 수 없는 변수 ${" + t + "} (허용: "
                                            + Substitution.ENV_VARS + ")");
                                }
                            }
                            senv.put(e.getKey(), v);
                        }
                    }
                    svc = new ServiceContribution(optLit(sn, sp, "imageVariant", null), Map.copyOf(senv));
                }
                HookConfig prepare = n.has("prepare") ? hook(n.get("prepare"), p + ".prepare") : null;
                HookConfig cleanup = n.has("cleanup") ? hook(n.get("cleanup"), p + ".cleanup") : null;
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
                return new CommandInjectorConfig(Map.copyOf(faults), point, unit, vm, st,
                        optLit(n, p, "selfTestTarget", null),
                        optInt(n, p, "hookTimeoutSeconds", CommandInjectorConfig.DEFAULT_HOOK_TIMEOUT), svc, prepare, cleanup,
                        optLit(n, p, "tool", null), optLit(n, p, "toolVersion", null));
            }
            default -> throw err(p + ".type", "toxiproxy 또는 command 여야 한다: " + type);
        }
    }

    private FaultCommandConfig faultCommand(JsonNode n, String p) {
        keys(n, p, "inject", "recover", "verify", "verifyExpect", "verifyCleanExpect", "verifyCleanCommand",
                "timeoutSeconds");
        List<String> inject = argv(req(n, p, "inject"), p + ".inject");
        List<String> recover = argv(req(n, p, "recover"), p + ".recover");
        List<String> verify = n.has("verify") ? argv(n.get("verify"), p + ".verify") : null;
        List<String> verifyClean = n.has("verifyCleanCommand")
                ? argv(n.get("verifyCleanCommand"), p + ".verifyCleanCommand") : null;
        String cleanExpect = optLit(n, p, "verifyCleanExpect", null);
        if (verifyClean != null && cleanExpect == null) {
            // 출력 해석은 verifyCleanExpect 와의 문자 그대로 비교뿐이다(REQ-126) — 기대값 없이는 판정할 수 없다
            throw err(p + ".verifyCleanExpect", "verifyCleanCommand 를 쓰면 verifyCleanExpect 가 필요하다");
        }
        return new FaultCommandConfig(inject, recover, verify, optLit(n, p, "verifyExpect", null),
                optInt(n, p, "timeoutSeconds", 30), cleanExpect, verifyClean);
    }

    /** prepare/cleanup 훅. stack 범위는 의존성 변수(dep.*, fault.*)를 쓸 수 없다(REQ-071). */
    private HookConfig hook(JsonNode raw, String p) {
        JsonNode n = obj(raw, p);
        keys(n, p, "scope", "argv");
        HookConfig.Scope scope = enumOf(HookConfig.Scope.class, reqText(n, p, "scope"), p + ".scope",
                Map.of("stack", "STACK", "dependency", "DEPENDENCY"));
        List<String> argv = argv(req(n, p, "argv"), p + ".argv");
        if (scope == HookConfig.Scope.STACK) {
            for (int i = 0; i < argv.size(); i++) {
                for (String t : Substitution.tokens(argv.get(i))) {
                    if (t.startsWith("chaos.") && Substitution.DEP_VARS.contains(t.substring(6))) {
                        throw err(p + ".argv[" + i + "]", "scope: stack 훅에서는 의존성 변수 ${" + t
                                + "} 를 쓸 수 없다(scope: dependency 로 지정)");
                    }
                }
            }
        }
        return new HookConfig(scope, argv);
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
        keys(n, p, "targets", "injectors", "domains", "scenarios", "wiring", "repeat");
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
        Map<ScenarioId, Integer> repeat = new EnumMap<>(ScenarioId.class);
        if (n.has("repeat")) {
            JsonNode rp = obj(n.get("repeat"), p + ".repeat");
            for (Iterator<Map.Entry<String, JsonNode>> it = rp.fields(); it.hasNext(); ) {
                var e = it.next();
                String kp = p + ".repeat." + e.getKey();
                ScenarioId sid;
                try {
                    sid = ScenarioId.fromId(e.getKey());
                } catch (IllegalArgumentException ex) {
                    throw err(kp, ex.getMessage());
                }
                if (!e.getValue().canConvertToInt()) {
                    throw err(kp, "정수여야 한다");
                }
                int cnt = e.getValue().asInt();
                if (cnt < 1 || cnt > 5) {
                    throw err(kp, "반복 수는 1~5 여야 한다: " + cnt);
                }
                repeat.put(sid, cnt);
            }
        }
        return new RunConfig(List.copyOf(targets), injectors == null ? null : List.copyOf(injectors),
                Set.copyOf(domains), scenarios == null ? null : List.copyOf(scenarios), Map.copyOf(wiring),
                Map.copyOf(repeat));
    }

    // ------------------------------------------------------------- semantic

    private void validate(HarnessConfig cfg) {
        if (cfg.version() != 1) {
            throw err("version", "지원하는 버전은 1 이다: " + cfg.version());
        }
        // selfTest: infra 주입기는 하니스 self-test(서비스 없는 infraOnly 스택)를 돈다(REQ-020, REQ-067)
        cfg.injectors().forEach((name, ic) -> {
            try {
                validateForInfraOnly(name, ic);
            } catch (ConfigException e) {
                throw err(e.yamlPath(), e.detail());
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
            if (r.wiring().containsKey(Domain.SERVICE)) {
                throw err(p + ".wiring.SERVICE", "SERVICE 는 서비스 자신이라 배선 개념이 없다(스택은 DB 를 direct 로 둔다)");
            }
            validateRepeat(cfg, r, p);
            validateVariants(cfg, r, p);
        }
        cfg.injectors().forEach((name, ic) -> validateSelfTestTarget(cfg, name, ic));
    }

    /** repeat 키는 그 항목의 시나리오여야 하고, 반복(>1)은 비교 저장소에서만 쓴다(REQ-074). */
    private void validateRepeat(HarnessConfig cfg, RunConfig r, String p) {
        for (var e : r.repeat().entrySet()) {
            String kp = p + ".repeat." + e.getKey().id();
            boolean inRun = r.domains().stream().anyMatch(d -> (r.scenarios() != null ? r.scenarios()
                    : ScenarioId.defaults(d)).contains(e.getKey()) && e.getKey().domains().contains(d));
            if (!inRun) {
                throw err(kp, "이 항목의 시나리오가 아니다: " + e.getKey().id());
            }
            if (e.getValue() > 1 && !cfg.report().isCompare()) {
                throw err(kp, "반복(repeat>1)은 비교 셀 저장소(report.cellStore)에서만 쓸 수 있다");
            }
        }
    }

    /** 서비스 변형을 요구하는 주입기는 짝지어진 대상이 그 변형을 선언해야 한다(REQ-068). */
    private void validateVariants(HarnessConfig cfg, RunConfig r, String p) {
        if (r.injectors() == null) {
            return;
        }
        for (String inj : r.injectors()) {
            String variant = variantOf(cfg.injectors().get(inj));
            if (variant == null) {
                continue;
            }
            for (String tn : r.targets()) {
                if (!cfg.target(tn).variants().containsKey(variant)) {
                    throw err(p, "주입기 " + inj + " 는 변형 이미지 '" + variant + "' 를 요구하는데 대상 " + tn
                            + " 에 variants." + variant + " 가 없다");
                }
            }
        }
    }

    private static String variantOf(InjectorConfig ic) {
        return ic instanceof CommandInjectorConfig c && c.service() != null ? c.service().imageVariant() : null;
    }

    /** selfTest: service 주입기의 self-test 대상이 있고 필요한 변형을 선언했는지(REQ-068, REQ-086). */
    private void validateSelfTestTarget(HarnessConfig cfg, String name, InjectorConfig ic) {
        if (!(ic instanceof CommandInjectorConfig c) || c.selfTest() == SelfTestMode.INFRA) {
            return;
        }
        String p = "injectors." + name + ".selfTestTarget";
        TargetConfig t;
        if (c.selfTestTarget() != null) {
            t = cfg.targets().stream().filter(x -> x.name().equals(c.selfTestTarget())).findFirst()
                    .orElseThrow(() -> err(p, "정의되지 않은 대상: " + c.selfTestTarget()));
        } else {
            t = cfg.publicTargets().stream().findFirst()
                    .orElseThrow(() -> err(p, "selfTestTarget 이 없고 visibility: public 대상도 없다"));
        }
        String variant = variantOf(ic);
        if (variant != null && !t.variants().containsKey(variant)) {
            throw err(p, "self-test 대상 " + t.name() + " 에 variants." + variant + " 가 없다");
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

    /** 치환을 허용하지 않는 필드의 필수 문자열(REQ-020): ${…} 는 로드 오류, $${ 는 이스케이프. */
    private String reqLit(JsonNode n, String p, String k) {
        try {
            return Substitution.literal(reqText(n, p, k));
        } catch (IllegalArgumentException e) {
            throw err(join(p, k), e.getMessage());
        }
    }

    private String optLit(JsonNode n, String p, String k, String def) {
        return n.has(k) ? reqLit(n, p, k) : def;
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
