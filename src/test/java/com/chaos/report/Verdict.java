package com.chaos.report;

/** 셀 판정. PASS/RED 는 판정식에서, NS/NA/INVALID 는 실행 규칙에서 정해진다(설계 5.3·5.6). */
public enum Verdict {
    PASS("pass"), RED("red"), NS("N/S"), NA("N/A"), INVALID("INVALID");

    private final String display;

    Verdict(String display) {
        this.display = display;
    }

    public String display() {
        return display;
    }
}
