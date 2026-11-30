package com.chaos.support;

import com.chaos.config.ServiceContribution;
import com.chaos.config.Substitution;
import java.util.LinkedHashMap;
import java.util.Map;

/** 서비스 컨테이너 env 병합: 대상 env 뒤에 주입기 기여 env 를 적용하고 ${chaos.target.profile} 을 치환한다(REQ-069). */
public final class ServiceEnv {

    private ServiceEnv() {
    }

    public static Map<String, String> compute(Map<String, String> targetEnv, String targetProfile,
                                              ServiceContribution c) {
        Map<String, String> out = new LinkedHashMap<>(targetEnv);
        if (c != null) {
            c.env().forEach((k, v) -> out.put(k, Substitution.apply(v, Map.of("target.profile", targetProfile))));
        }
        return out;
    }
}
