package com.chaos.ctk;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.Unit;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class CtkJournalTest {

    static final ObjectMapper M = new ObjectMapper();

    @Test
    @DisplayName("REQ-097: CTK 저널의 status 는 가설이 깨져도 completed 다 — deviated 필드로 deviated 를 낸다")
    void deviatedFromSeparateField() throws Exception {
        assertThat(CtkJournal.status(M.readTree("{\"status\":\"completed\",\"deviated\":true}"))).isEqualTo("deviated");
        assertThat(CtkJournal.status(M.readTree("{\"status\":\"completed\",\"deviated\":false}"))).isEqualTo("completed");
        assertThat(CtkJournal.status(M.readTree("{\"status\":\"failed\",\"deviated\":false}"))).isEqualTo("failed");
        assertThat(CtkJournal.status(M.readTree("{}"))).isEqualTo("failed");
        assertThat(CtkJournal.rolledBack(M.readTree("{\"rollbacks\":[{}]}"))).isTrue();
    }
}
