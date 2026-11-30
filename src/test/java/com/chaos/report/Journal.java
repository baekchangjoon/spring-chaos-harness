package com.chaos.report;

import com.chaos.injector.FaultKind;
import com.chaos.injector.Verification;

/** 주입기 저널(설계 5.6). 원자료는 build/chaos/&lt;runId&gt;/journal.jsonl — Task 9 에서 파일 구현. */
public interface Journal {

    /**
     * source = selftest | report | prepare | cleanup. domain·wiring·attempt·verifyMode·stackId 는 2단계에서 추가됐고
     * 이전 행에는 없다(null 로 읽는다). prepare/cleanup 행은 kind·scenarioId 가 null 이고 소요를 injectMs 에 둔다.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    record JournalEntry(String runId, String harnessSha, String injector, String target, String scenarioId,
                        FaultKind kind, long injectMs, long recoverMs, Verification verifyActive,
                        Verification verifyClean, String error, String source,
                        String domain, String wiring, Integer attempt, String verifyMode, String stackId) {

        /** 1단계 형식(새 필드 없음). */
        public JournalEntry(String runId, String harnessSha, String injector, String target, String scenarioId,
                            FaultKind kind, long injectMs, long recoverMs, Verification verifyActive,
                            Verification verifyClean, String error, String source) {
            this(runId, harnessSha, injector, target, scenarioId, kind, injectMs, recoverMs, verifyActive,
                    verifyClean, error, source, null, null, null, null, null);
        }
    }

    void append(JournalEntry entry);

    Journal NOOP = e -> { };
}
