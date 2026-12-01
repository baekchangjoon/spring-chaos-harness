package com.chaos.selftest;

import com.chaos.config.ConfigLoader;
import com.chaos.config.Domain;
import com.chaos.config.HarnessConfig;
import com.chaos.config.ReportConfig;
import com.chaos.config.Wiring;
import com.chaos.image.Proc;
import com.chaos.plan.RunUnit;
import com.chaos.plan.ScenarioId;
import com.chaos.report.FileJournal;
import com.chaos.report.RunContext;
import java.nio.file.Path;
import java.util.List;

/** 자원 self-test(REQ-127~130) 공용: 전용 설정 로드, 단위·실행 컨텍스트, 서비스 컨테이너 상태 조회. */
final class ResourceSelfTestSupport {

    static final Path ROOT = ConfigLoader.rootDir();
    /** -Pchaos.config 와 무관한 자원 self-test 전용 설정(가짜 주입기 noop·failing·verify-error·killer). */
    static final Path RES_FILE = ROOT.resolve("src/test/resources/resource-selftest.yaml");
    /** 제한 원복의 메모리 완화값(2GiB, InstanceFaults.restoreMemory). */
    static final long RELAXED_MEMORY_BYTES = 2L * 1024 * 1024 * 1024;

    private ResourceSelfTestSupport() {
    }

    static HarnessConfig resourceConfig() {
        return ConfigLoader.load(RES_FILE, System.getenv(), ROOT);
    }

    /** 같은 설정에서 셀 저장소만 전용 경로로 바꾼다(실행 산출물이 레포의 저장소에 섞이지 않게). */
    static HarnessConfig withCellStore(HarnessConfig c, Path store) {
        ReportConfig r = c.report();
        return new HarnessConfig(c.version(), c.stack(), c.defaults(), c.targets(), c.injectors(), c.runs(), c.file(),
                c.root(), new ReportConfig(store.toAbsolutePath().toString(), r.gapReport(), r.keepJournals()));
    }

    static RunUnit unit(HarnessConfig cfg, String injector, ScenarioId s) {
        return new RunUnit(cfg.target("petclinic"), injector, Wiring.NA, Domain.SERVICE, List.of(s));
    }

    /** 전용 실행 디렉터리(&lt;dir&gt;/&lt;runId&gt;)의 독립 실행 컨텍스트. */
    static RunContext context(Path dir, String runId) {
        return RunContext.of(runId, "selftest", new FileJournal(dir.resolve(runId).resolve("journal.jsonl")), dir);
    }

    /** docker inspect 한 값. */
    static String inspect(String containerId, String template) {
        Proc p = Proc.run(ROOT, List.of("docker", "inspect", "-f", template, containerId));
        if (!p.ok()) {
            throw new IllegalStateException("docker inspect 실패: " + p.out());
        }
        return p.out().strip();
    }

    /** Pumba stress 보조 컨테이너 수(라벨 com.gaiaadm.pumba.kind=stress + target=서비스 ID, REQ-153). */
    static int stressHelpers(String serviceId) {
        Proc p = Proc.run(ROOT, List.of("docker", "ps", "-aq", "--filter", "label=com.gaiaadm.pumba.kind=stress",
                "--filter", "label=com.gaiaadm.pumba.target=" + serviceId));
        return (int) p.out().lines().filter(l -> !l.isBlank()).count();
    }
}
