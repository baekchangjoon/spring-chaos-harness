package com.chaos.selftest;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.ConfigLoader;
import com.chaos.config.HarnessConfig;
import com.chaos.support.Unit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Unit
class SelfTestEnumerationTest {

    static final Path ROOT = Path.of(System.getProperty("user.dir")).toAbsolutePath();

    @TempDir
    Path tmp;

    @Test
    @DisplayName("REQ-067: infra self-test 와 서비스 self-test 의 주입기 열거는 서로 배타적이다")
    void infraAndServiceSplit() throws Exception {
        String yaml = """
                version: 1
                targets:
                  - name: petclinic
                    image: chaos-petclinic:local
                    port: 8080
                    profile: mysql
                    health: /actuator/health
                    baseline: /owners
                    stimulus: /owners
                    db: { kind: mysql, schema: petclinic }
                injectors:
                  toxiproxy: { type: toxiproxy }
                  svc:
                    type: command
                    injectionPoint: IN_PROCESS
                    unit: u
                    verifyMode: self-reported
                    selfTest: service
                    faults:
                      LATENCY:
                        inject: [x, "${chaos.service.container}"]
                        recover: [x]
                      DOWN_REFUSE: unsupported
                      DOWN_BLACKHOLE: unsupported
                      RESET: unsupported
                      TIMEOUT: unsupported
                      BANDWIDTH: unsupported
                      CPU_SATURATE: unsupported
                      MEM_PRESSURE: unsupported
                      CALL_ERROR: unsupported
                runs:
                  - { targets: [petclinic], injectors: [toxiproxy, svc], domains: [DB] }
                """;
        Path f = tmp.resolve("c.yaml");
        Files.writeString(f, yaml);
        HarnessConfig cfg = ConfigLoader.load(f, Map.of(), ROOT);
        assertThat(SelfTestEnumeration.infraInjectors(cfg)).containsExactly("toxiproxy");
        assertThat(SelfTestEnumeration.serviceInjectors(cfg)).containsExactly("svc");
    }

    @Test
    @DisplayName("REQ-073: 보조 컨테이너가 있어야 하는 주입기에서 0개면 라벨 검사가 공허하게 통과하지 않는다")
    void helperLabelCheckNotVacuous() {
        assertThat(SelfTestEnumeration.helperLabelProblem(0, 0, true)).isPresent();
        assertThat(SelfTestEnumeration.helperLabelProblem(1, 2, true)).isPresent();
        assertThat(SelfTestEnumeration.helperLabelProblem(1, 1, true)).isEmpty();
        assertThat(SelfTestEnumeration.helperLabelProblem(0, 0, false)).isEmpty();
        assertThat(SelfTestEnumeration.helperLabelProblem(0, 1, false)).isPresent();
    }

    @Test
    @DisplayName("REQ-073: 사이드카(prepare dependency)·상주 Pumba 를 쓰는 주입기만 장애 중 보조 컨테이너를 기대한다")
    void expectsLiveHelperFromConfig() {
        HarnessConfig cfg = ConfigLoader.load(ROOT.resolve("config/compare-petclinic.yaml"), Map.of(), ROOT);
        Map<String, Boolean> expected = Map.of("pumba", true, "chaosblade-net", true, "netem", false,
                "chaosblade-jvm", false, "cm4sb", false);
        expected.forEach((name, want) -> assertThat(SelfTestEnumeration.expectsLiveHelper(
                (com.chaos.config.CommandInjectorConfig) cfg.injectors().get(name))).as(name).isEqualTo(want));
    }

    @Test
    @DisplayName("REQ-134: selfTest: resource 주입기는 resourceInjectors 에만, service 주입기는 serviceInjectors 에만 열거된다")
    void resourceAndServiceSplit() throws Exception {
        String yaml = """
                version: 1
                targets:
                  - name: petclinic
                    image: chaos-petclinic:local
                    port: 8080
                    profile: mysql
                    health: /actuator/health
                    baseline: /owners
                    stimulus: /owners
                    db: { kind: mysql, schema: petclinic }
                injectors:
                  toxiproxy: { type: toxiproxy }
                  svc:
                    type: command
                    injectionPoint: IN_PROCESS
                    unit: u
                    verifyMode: self-reported
                    selfTest: service
                    faults: { LATENCY: { inject: [x, "${chaos.service.container}"], recover: [x] }, DOWN_REFUSE: unsupported, DOWN_BLACKHOLE: unsupported, RESET: unsupported, TIMEOUT: unsupported, BANDWIDTH: unsupported, CPU_SATURATE: unsupported, MEM_PRESSURE: unsupported, CALL_ERROR: unsupported }
                  res:
                    type: command
                    injectionPoint: CONTAINER_RUNTIME
                    unit: u
                    verifyMode: independent
                    selfTest: resource
                    faults: { CPU_SATURATE: { inject: [x, "${chaos.service.container}", "${chaos.fault.workers}"], recover: [x] }, LATENCY: unsupported, DOWN_REFUSE: unsupported, DOWN_BLACKHOLE: unsupported, RESET: unsupported, TIMEOUT: unsupported, BANDWIDTH: unsupported, MEM_PRESSURE: unsupported, CALL_ERROR: unsupported }
                runs:
                  - { targets: [petclinic], injectors: [toxiproxy], domains: [DB] }
                """;
        Path f = tmp.resolve("r.yaml");
        Files.writeString(f, yaml);
        HarnessConfig cfg = ConfigLoader.load(f, Map.of(), ROOT);
        assertThat(SelfTestEnumeration.resourceInjectors(cfg)).containsExactly("res");
        assertThat(SelfTestEnumeration.serviceInjectors(cfg)).containsExactly("svc");
        assertThat(SelfTestEnumeration.infraInjectors(cfg)).containsExactly("toxiproxy");
    }
}
