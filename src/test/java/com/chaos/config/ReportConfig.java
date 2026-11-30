package com.chaos.config;

/** 리포트 산출 설정(2단계 설계 6.9). 기본값은 1단계 동작(gap 저장소, gap 리포트 렌더링, 저널 사본 없음). */
public record ReportConfig(String cellStore, boolean gapReport, boolean keepJournals) {

    public static final String GAP_STORE = "docs/reports/gap-cells.json";

    public static final ReportConfig DEFAULT = new ReportConfig(GAP_STORE, true, false);

    /** gap 저장소가 아닌 저장소(비교 실행)인가. */
    public boolean isCompare() {
        return !GAP_STORE.equals(cellStore);
    }
}
