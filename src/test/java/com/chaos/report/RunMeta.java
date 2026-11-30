package com.chaos.report;

import java.util.List;

/** 리포트 실행 메타(build/chaos/&lt;runId&gt;/meta.json). */
public record RunMeta(String runId, String configPath, String harnessSha, List<String> skipped, String cellStore) {

    /** cellStore 없는 형식(1단계, gap 저장소). */
    public RunMeta(String runId, String configPath, String harnessSha, List<String> skipped) {
        this(runId, configPath, harnessSha, skipped, null);
    }

    /** 이 실행이 쓴 셀 저장소(없으면 gap 저장소). */
    public String storeOrGap() {
        return cellStore == null ? com.chaos.config.ReportConfig.GAP_STORE : cellStore;
    }
}
