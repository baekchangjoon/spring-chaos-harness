package com.chaos.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chaos.config.DbConfig;
import com.chaos.config.Dependencies;
import com.chaos.config.TargetConfig;
import com.chaos.config.Visibility;
import com.chaos.support.ChaosStack;
import com.chaos.support.DbKind;
import com.chaos.support.Unit;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class StrictImageGateTest {

    static final TargetConfig T = new TargetConfig("petclinic", "chaos-petclinic:local", 8080, "mysql", "/h", "/b", "/s",
            new DbConfig(DbKind.MYSQL, "s", null), Map.of(), Dependencies.NONE, null, null, Visibility.PUBLIC);

    @Test
    @DisplayName("REQ-083: strict 이고 stale 이면 실패, strict 아니면 노후 검사를 하지 않는다")
    void strictPropagatedAndEnforcedBeforeStart() {
        List<String> calls = new ArrayList<>();
        StrictImageGate.Freshness stale = (t, v) -> {
            calls.add(t.name() + "/" + v);
            return new ImageFreshness.Report(t.name(), List.of("기본 이미지 바뀜"), false);
        };
        assertThatThrownBy(() -> StrictImageGate.check(T, "cm4sb", Path.of("."), true, stale))
                .isInstanceOf(AssertionError.class).hasMessageContaining("기본 이미지 바뀜");
        assertThat(calls).containsExactly("petclinic/cm4sb");
        StrictImageGate.check(T, null, Path.of("."), false, stale);
        assertThat(calls).hasSize(1);

        // 스택은 컨테이너를 띄우기 전에 게이트를 지난다
        ChaosStack stack = ChaosStack.forTarget(T, Map.of(), null).withImageGate(true, stale);
        assertThatThrownBy(stack::start).isInstanceOf(AssertionError.class);
        assertThat(stack.dbStarted()).isFalse();
        stack.close();
    }
}
