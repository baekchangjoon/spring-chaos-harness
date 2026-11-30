package com.chaos.injector;

/** 주입 확인 방식(2단계 설계 6.3). INDEPENDENT = 도구 밖에서 상태를 조회, SELF_REPORTED = 도구의 자기 보고. */
public enum VerifyMode {
    INDEPENDENT("independent"), SELF_REPORTED("self-reported");

    private final String yaml;

    VerifyMode(String yaml) {
        this.yaml = yaml;
    }

    public String yaml() {
        return yaml;
    }

    /** YAML 값으로 찾는다. 없으면 null. */
    public static VerifyMode fromYaml(String v) {
        for (VerifyMode m : values()) {
            if (m.yaml.equals(v)) {
                return m;
            }
        }
        return null;
    }
}
