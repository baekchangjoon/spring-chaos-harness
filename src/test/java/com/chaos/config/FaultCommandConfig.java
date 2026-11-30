package com.chaos.config;

import java.util.List;

/** 장애 1종의 주입·복구·검증 argv(치환 전 원문). verify 가 없으면 검증은 UNVERIFIED. */
public record FaultCommandConfig(List<String> inject, List<String> recover, List<String> verify,
                                 String verifyExpect, int timeoutSeconds, String verifyCleanExpect) {

    /** verifyCleanExpect 없는 형식. */
    public FaultCommandConfig(List<String> inject, List<String> recover, List<String> verify, String verifyExpect,
                              int timeoutSeconds) {
        this(inject, recover, verify, verifyExpect, timeoutSeconds, null);
    }
}
