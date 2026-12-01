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
            case SERVICE -> throw new IllegalArgumentException("SERVICE 는 프록시 대상이 아니다");
        };
    }

    public static String proxyName(Dependency dep) {
        if (dep == Dependency.SERVICE) {
            throw new IllegalArgumentException("SERVICE 는 프록시 대상이 아니다");
        }
        return dep.name().toLowerCase() + "proxy";
    }

    /** 의존성 컨테이너의 네트워크 alias. */
    public static String alias(Dependency dep) {
        if (dep == Dependency.SERVICE) {
            throw new IllegalArgumentException("SERVICE 는 의존성 컨테이너가 아니다(alias 없음)");
        }
        return dep.name().toLowerCase();
    }
}
