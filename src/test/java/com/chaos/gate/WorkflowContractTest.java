package com.chaos.gate;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.Unit;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class WorkflowContractTest {

    static final Path ROOT = Path.of(System.getProperty("user.dir")).toAbsolutePath();
    static final YAMLMapper YAML = new YAMLMapper();

    static List<String> runs(JsonNode job) {
        List<String> out = new ArrayList<>();
        job.path("steps").forEach(s -> {
            if (s.has("run")) {
                out.add(s.get("run").asText());
            }
        });
        return out;
    }

    static int index(List<String> runs, String needle) {
        for (int i = 0; i < runs.size(); i++) {
            if (runs.get(i).contains(needle)) {
                return i;
            }
        }
        return -1;
    }

    @Test
    @DisplayName("REQ-100: compare.yml — 수동·주 1회·PR 라벨 run-compare 트리거, 단계 순서, 시간 상한, 동시 실행 제한, 산출물")
    void compareWorkflowShape() throws Exception {
        JsonNode w = YAML.readTree(ROOT.resolve(".github/workflows/compare.yml").toFile());
        JsonNode on = w.get("on");
        assertThat(on.has("workflow_dispatch")).isTrue();
        assertThat(on.path("schedule").get(0).path("cron").asText()).isNotBlank();
        assertThat(on.path("pull_request").path("types").toString()).contains("labeled");
        JsonNode job = w.path("jobs").path("compare");
        assertThat(job.path("if").asText()).contains("run-compare");
        assertThat(job.path("timeout-minutes").asInt()).isGreaterThanOrEqualTo(120);
        assertThat(w.has("concurrency") || job.has("concurrency")).isTrue();
        List<String> r = runs(job);
        int fetch = index(r, "fetchTools buildImages");
        int self = index(r, "serviceSelfTest");
        int leak1 = index(r, "verify-no-leaks.sh --all-labels --tc-image");
        int report = index(r, "compareReport");
        assertThat(fetch).isGreaterThanOrEqualTo(0);
        assertThat(r.get(fetch)).contains("-Pchaos.strictImages=true").contains("config/compare-petclinic.yaml");
        assertThat(self).isGreaterThan(fetch);
        assertThat(r.get(self)).contains("-Pchaos.strictImages=true");
        assertThat(leak1).isGreaterThan(self);
        assertThat(report).isGreaterThan(leak1);
        assertThat(r.get(report)).contains("-Pchaos.strictImages=true");
        assertThat(r.subList(report + 1, r.size())).anyMatch(x -> x.contains("verify-no-leaks.sh --all-labels --tc-image"));
        assertThat(job.path("steps").toString()).contains("upload-artifact").contains("compare-cells.json")
                .contains("matrix.md").contains("ctk-results.json");
    }

    @Test
    @DisplayName("REQ-100: PR 게이트는 비교 설정을 검증한다")
    void gateValidatesCompareConfig() throws Exception {
        JsonNode w = YAML.readTree(ROOT.resolve(".github/workflows/gate.yml").toFile());
        assertThat(runs(w.path("jobs").path("gate")))
                .anyMatch(x -> x.contains("validateChaosConfig -Pchaos.config=config/compare-petclinic.yaml"));
    }

    @Test
    @DisplayName("REQ-145: compare.yml self-test 단계 이름은 \"서비스 스택 self-test\"이고, 누수 검증은 Pumba stress 보조 컨테이너도 본다(REQ-153)")
    void compareSelfTestStepNameAndStressLeakCheck() throws Exception {
        JsonNode job = YAML.readTree(ROOT.resolve(".github/workflows/compare.yml").toFile()).path("jobs").path("compare");
        List<JsonNode> self = new ArrayList<>();
        List<JsonNode> leak = new ArrayList<>();
        job.path("steps").forEach(s -> {
            String run = s.path("run").asText();
            if (run.contains("serviceSelfTest")) {
                self.add(s);
            }
            if (run.contains("verify-no-leaks.sh")) {
                leak.add(s);
            }
        });
        assertThat(self).hasSize(1);
        assertThat(self.get(0).path("name").asText()).isEqualTo("서비스 스택 self-test");
        assertThat(leak).hasSize(2).allSatisfy(s -> assertThat(s.path("run").asText())
                .contains("--all-labels").contains("--tc-image").contains("--stress-image"));
    }
}
