package com.chaos.config;

/** 의존성 트래픽 배선. NA = 배선 개념이 없는 셀(INSTANCE). */
public enum Wiring {
    PROXIED("proxied"), DIRECT("direct"), NA("n/a");

    private final String display;

    Wiring(String display) {
        this.display = display;
    }

    public String display() {
        return display;
    }

    public static Wiring fromDisplay(String s) {
        for (Wiring w : values()) {
            if (w.display.equals(s)) {
                return w;
            }
        }
        throw new IllegalArgumentException("알 수 없는 배선: " + s);
    }
}
