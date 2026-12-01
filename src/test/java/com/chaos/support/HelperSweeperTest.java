package com.chaos.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.dockerjava.api.exception.ConflictException;
import com.github.dockerjava.api.exception.NotFoundException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-073: 스윕은 이미 없거나 이미 지워지는 중인 컨테이너를 건너뛰고 나머지를 계속 지운다. */
@Unit
class HelperSweeperTest {

    @Test
    @DisplayName("REQ-073: 409(removal already in progress)는 이미 지워지는 중으로 보고 나머지를 계속 지운다")
    void conflictInProgressContinuesSweep() {
        List<String> removed = new ArrayList<>();
        HelperSweeper.removeAll(List.of("a", "b", "c"), id -> {
            if (id.equals("a")) {
                throw new ConflictException("removal of container a is already in progress");
            }
            if (id.equals("b")) {
                throw new NotFoundException("No such container: b");
            }
            removed.add(id);
        });
        assertThat(removed).containsExactly("c");
    }

    @Test
    @DisplayName("REQ-073: 진행 중 제거가 아닌 다른 409 는 묻지 않는다(나머지를 지운 뒤 던진다)")
    void otherConflictStillFails() {
        List<String> removed = new ArrayList<>();
        List<String> ids = List.of("a", "b");
        java.util.function.Consumer<String> remover = id -> {
            if (id.equals("a")) {
                throw new ConflictException("You cannot remove a running container");
            }
            removed.add(id);
        };
        assertThatThrownBy(() -> HelperSweeper.removeAll(ids, remover)).isInstanceOf(ConflictException.class);
        assertThat(removed).containsExactly("b");
    }
}
