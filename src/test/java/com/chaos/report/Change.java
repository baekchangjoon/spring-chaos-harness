package com.chaos.report;

/** 기준선 대비 셀 변화 분류(설계 5.14-4 전이 표). */
public enum Change {
    KEPT_PASS("유지(pass)"), KEPT_RED("유지(red)"), KEPT_NA("유지(N/A)"), NEW_RED("신규 red"), RESOLVED("해소"),
    UNJUDGEABLE_NS("판정 불가(N/S)"), UNJUDGEABLE_NA("판정 불가(N/A)"), UNJUDGEABLE_INVALID("판정 불가(INVALID)"),
    CHANGED("판정 변경"), NOT_RUN("미실행"), GONE("사라진 셀"), NEW("신규 셀");

    private final String display;

    Change(String display) {
        this.display = display;
    }

    public String display() {
        return display;
    }
}
