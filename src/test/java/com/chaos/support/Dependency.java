package com.chaos.support;

/**
 * 장애를 주입할 수 있는 인프라 의존성. 각 의존성은 Toxiproxy 상에서 고유한 프록시 포트를
 * 갖고, 서비스는 해당 포트를 경유하도록 배선된다.
 */
public enum Dependency {

    DB(8666),
    KAFKA(8667),
    REDIS(8668);

    private final int proxyPort;

    Dependency(int proxyPort) {
        this.proxyPort = proxyPort;
    }

    /** Toxiproxy 컨테이너 내부에서 이 의존성 트래픽을 받는 포트. */
    public int proxyPort() {
        return proxyPort;
    }

    public String proxyName() {
        return name().toLowerCase() + "proxy";
    }
}
