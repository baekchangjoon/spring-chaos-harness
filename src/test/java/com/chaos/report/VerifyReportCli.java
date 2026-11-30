package com.chaos.report;

import com.chaos.config.ConfigLoader;
import com.chaos.config.HarnessConfig;
import java.util.List;

/** Gradle verifyReport 진입점. 위반이나 산출물 부재면 exit 1(REQ-059). */
public final class VerifyReportCli {

    private VerifyReportCli() {
    }

    public static void main(String[] args) {
        HarnessConfig cfg = ConfigLoader.loadDefault();
        var dir = RunMetaIo.latestReportDir(cfg.root().resolve("build/chaos"), cfg.report().cellStore());
        if (dir.isEmpty()) {
            System.err.println("verifyReport: 산출물 없음 — build/chaos 에 meta.json·cells.jsonl 이 있는 실행이 없다");
            System.exit(1);
        }
        List<String> violations = ReportVerifier.verify(dir.get(), cfg);
        if (!violations.isEmpty()) {
            System.err.println("verifyReport: 위반 " + violations.size() + "건 (" + dir.get().getFileName() + ")");
            violations.forEach(x -> System.err.println("  - " + x));
            System.exit(1);
        }
        System.out.println("verifyReport: OK (" + dir.get().getFileName() + ")");
    }
}
