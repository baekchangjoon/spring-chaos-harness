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
}
