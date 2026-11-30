package com.chaos.report;

import com.chaos.injector.FaultKind;
import com.chaos.injector.Verification;

/** 주입기 저널(설계 5.6). 원자료는 build/chaos/&lt;runId&gt;/journal.jsonl — Task 9 에서 파일 구현. */
public interface Journal {

    /** source = selftest | report. */
    record JournalEntry(String runId, String harnessSha, String injector, String target, String scenarioId,
                        FaultKind kind, long injectMs, long recoverMs, Verification verifyActive,
                        Verification verifyClean, String error, String source) {
    }

    void append(JournalEntry entry);

    Journal NOOP = e -> { };
}
