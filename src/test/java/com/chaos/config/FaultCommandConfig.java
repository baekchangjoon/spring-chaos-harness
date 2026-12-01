package com.chaos.config;

import java.util.List;

/**
 * 장애 1종의 주입·복구·검증 argv(치환 전 원문). verify 가 없으면 검증은 UNVERIFIED.
 * verifyCleanCommand 는 원복 확인 전용 argv(선택, 3단계 설계 5.4). null 이면 원복 확인도 verify 를 쓴다.
 */
public record FaultCommandConfig(List<String> inject, List<String> recover, List<String> verify,
                                 String verifyExpect, int timeoutSeconds, String verifyCleanExpect,
                                 List<String> verifyCleanCommand) {

    /** verifyCleanCommand 없는 형식(2단계). */
    public FaultCommandConfig(List<String> inject, List<String> recover, List<String> verify, String verifyExpect,
                              int timeoutSeconds, String verifyCleanExpect) {
        this(inject, recover, verify, verifyExpect, timeoutSeconds, verifyCleanExpect, null);
    }

    /** verifyCleanExpect 없는 형식. */
    public FaultCommandConfig(List<String> inject, List<String> recover, List<String> verify, String verifyExpect,
                              int timeoutSeconds) {
        this(inject, recover, verify, verifyExpect, timeoutSeconds, null);
    }
}
