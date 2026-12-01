package com.chaos.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.Unit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class ResourceBudgetTest {

    @Test
    @DisplayName("REQ-119: U0 491 → bytes 320MiB(335544320), activeMb 683, cleanMb 587")
    void u0Of491() {
        assertThat(ResourceBudget.of(491)).contains(new ResourceBudget(335544320L, 683, 587));
        assertThat(ResourceBudget.of(491).orElseThrow().bytesMb()).isEqualTo(320);
    }

    @Test
    @DisplayName("REQ-119: U0 768(여유 256 경계) → bytes 154MiB(161480704), activeMb 860, cleanMb 814")
    void u0Of768() {
        assertThat(ResourceBudget.of(768)).contains(new ResourceBudget(161480704L, 860, 814));
    }

    @Test
    @DisplayName("REQ-119: U0 769(여유 255 < 256) → empty(제한 하 여유 부족)")
    void u0Of769() {
        assertThat(ResourceBudget.of(769)).isEmpty();
        assertThat(ResourceBudget.of(2000)).isEmpty();
    }
}
