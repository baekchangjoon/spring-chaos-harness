package com.chaos.support;

/** 스택 배선 상수 — Toxiproxy 컨테이너 안에서 의존성별 프록시가 받는 포트(스택 소유). */
public final class StackWiring {

    private StackWiring() {
    }

    public static int proxyPort(Dependency dep) {
        return switch (dep) {
            case DB -> 8666;
            case KAFKA -> 8667;
            case REDIS -> 8668;
        };
    }

    public static String proxyName(Dependency dep) {
        return dep.name().toLowerCase() + "proxy";
    }

    /** 의존성 컨테이너의 네트워크 alias. */
    public static String alias(Dependency dep) {
        return dep.name().toLowerCase();
    }
}
