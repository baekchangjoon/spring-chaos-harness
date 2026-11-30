package com.chaos;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.HarnessConfig;
import com.chaos.ctk.CtkConditions;
import com.chaos.ctk.CtkContainers;
import com.chaos.image.Proc;
import com.chaos.injector.FaultInjector;
import com.chaos.injector.Injectors;
import com.chaos.report.CellStore;
import com.chaos.report.CtkResults;
import com.chaos.report.RunContext;
import com.chaos.scenario.ScenarioClassSupport;
import com.chaos.support.ChaosScenario;
import com.chaos.support.ChaosStack;
import com.chaos.support.Dependency;
import com.chaos.tools.ToolsLock;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;

/**
 * Chaos Toolkit 실험 3개(설계 6.8, REQ-097). 실험마다 petclinic -cm4sb 스택(DB proxied)을 띄우고 CTK 를 스택 네트워크에서
 * 돌린 뒤, 잔존 장애(CM4SB status, DB 프록시 enabled)를 하니스가 직접 확인한다. 결과는 셀 저장소가 아니라
 * docs/reports/ctk-results.json 에 남고, verifyReport 비교 검사가 그 내용을 강제한다(chaosReport 는 ignoreFailures).
 */
class CtkExperimentScenarioTest {

    @Test
    @ChaosScenario
    @DisplayName("REQ-097: Chaos Toolkit 실험 3개를 실행하고 잔존 장애가 없음을 기록한다")
    void experiments() throws Exception {
        HarnessConfig cfg = ScenarioClassSupport.config();
        RunContext ctx = RunContext.current();
        String reason = CtkConditions.reason(cfg);
        if (reason != null) {
            CtkConditions.recordSkip(ctx.dir(), reason);
            Assumptions.abort("CTK 생략: " + reason);
        }
        Path root = cfg.root();
        Path store = root.resolve(cfg.report().cellStore());
        int before = CellStore.load(store).cells().size();
        String image = ToolsLock.load(root).get("ctk.image");
        List<CtkResults.Experiment> results = new ArrayList<>();
        for (String exp : CtkResults.EXPECTED) {
            FaultInjector cm4sb = Injectors.create(CtkConditions.INJECTOR, cfg);
            try (ChaosStack stack = ChaosStack.forTarget(cfg.target(CtkConditions.TARGET), Map.of(), cm4sb)) {
                stack.start();
                GenericContainer<?> c = CtkContainers.create(stack.context().network(), root.resolve("ctk/experiments"),
                        exp + ".json", image, ChaosStack.RUN_ID);
                long t0 = System.nanoTime();
                try {
                    c.start();
                } catch (RuntimeException e) {
                    // 실험이 deviated 면 chaos 가 non-zero 로 끝난다 — 종료 자체는 정상이고 상태는 저널로 판단한다
                }
                long ms = (System.nanoTime() - t0) / 1_000_000;
                Path out = Files.createDirectories(ctx.dir().resolve("ctk").resolve(exp));
                String status = "failed";
                boolean rolledBack = false;
                try {
                    c.copyFileFromContainer(CtkContainers.JOURNAL, out.resolve("journal.json").toString());
                    c.copyFileFromContainer(CtkContainers.LOG, out.resolve("chaostoolkit.log").toString());
                    JsonNode j = CellStore.MAPPER.readTree(out.resolve("journal.json").toFile());
                    status = com.chaos.ctk.CtkJournal.status(j);
                    rolledBack = com.chaos.ctk.CtkJournal.rolledBack(j);
                } finally {
                    c.stop();
                }
                String svc = stack.context().containerId("service");
                String cm = Proc.run(root, List.of(root.resolve("scripts/injectors/cm4sb.sh").toString(), "status", svc,
                        String.valueOf(cfg.target(CtkConditions.TARGET).port()), "latency")).out().strip();
                boolean proxyUp = stack.context().proxy(Dependency.DB).orElseThrow().isEnabled();
                String residual = "clean".equals(cm) && proxyUp ? "clean" : "active";
                results.add(new CtkResults.Experiment(exp, status, ms, rolledBack, residual));
            }
        }
        CtkResults r = new CtkResults(ctx.runId(), results, null);
        Files.createDirectories(root.resolve("docs/reports"));
        CellStore.MAPPER.writeValue(root.resolve("docs/reports/ctk-results.json").toFile(), r);
        assertThat(results).allSatisfy(x -> assertThat(x.residual()).as(x.name()).isEqualTo("clean"));
        assertThat(CellStore.load(store).cells()).as("CTK 는 셀 저장소에 셀을 넣지 않는다").hasSize(before);
    }
}
