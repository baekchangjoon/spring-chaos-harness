package com.chaos.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.HttpProbe;
import com.chaos.support.Unit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class ScenarioJudgeTest {

    static final HttpProbe.Result BASE = new HttpProbe.Result(200, 5, false, null, 10);

    static HttpProbe.Result http(int status, long ms) {
        return new HttpProbe.Result(status, ms, false, null, 10);
    }

    static final HttpProbe.Result HANG = new HttpProbe.Result(HttpProbe.Result.TIMEOUT, 15000, true, "HttpTimeout", 0);

    @Test
    @DisplayName("REQ-028: 같은 프로브 결과면 주입기와 무관하게 같은 판정(판정식은 주입기를 입력으로 받지 않는다)")
    void sameProbeSameVerdictAcrossInjectors() {
        // 판정식 시그니처에 주입기가 없으므로 같은 입력 → 같은 출력. 기준선과 같은 경계값을 고정한다.
        assertThat(ScenarioJudge.s1(http(503, 10), BASE)).isEqualTo(ScenarioJudge.s1(http(503, 10), BASE));
        assertThat(ScenarioJudge.s1(http(503, 10), BASE).idealMet()).isTrue();
        assertThat(ScenarioJudge.s1(http(500, 10), BASE).idealMet()).isFalse();
        assertThat(ScenarioJudge.s1(HANG, BASE).minMet()).isFalse();
        assertThat(ScenarioJudge.s1(HANG, BASE).evidence()).startsWith("무한 hang");

        assertThat(ScenarioJudge.s2(http(500, 3100), BASE).idealMet()).isTrue();
        assertThat(ScenarioJudge.s2(http(499, 3100), BASE).idealMet()).isFalse();

        assertThat(ScenarioJudge.s3(http(499, 10), BASE).idealMet()).isTrue();
        assertThat(ScenarioJudge.s3(http(500, 10), BASE).idealMet()).isFalse();

        assertThat(ScenarioJudge.s4(new HttpProbe.PoolResult(15, 15, 14999)).idealMet()).isTrue();
        assertThat(ScenarioJudge.s4(new HttpProbe.PoolResult(15, 15, 15000)).idealMet()).isFalse();
        assertThat(ScenarioJudge.s4(new HttpProbe.PoolResult(14, 15, 100)).minMet()).isFalse();
        assertThat(ScenarioJudge.s4(new HttpProbe.PoolResult(13, 15, 30000)).evidence())
                .isEqualTo("동시 15req, 응답 13/15, 최대 30000ms");

        assertThat(ScenarioJudge.s5(true, 200).evidence()).isEqualTo("복구 후 status=200 복귀");
        assertThat(ScenarioJudge.s5(false, 200).minMet()).isFalse();

        assertThat(ScenarioJudge.s6(http(500, 10), BASE).idealMet()).isTrue();
        assertThat(ScenarioJudge.s6(HANG, BASE).minMet()).isFalse();
    }

    @Test
    @DisplayName("REQ-076: S7 은 S1 과 같은 기준 — 유한 시간 응답이 최소, 503 이 이상")
    void s7() {
        assertThat(ScenarioJudge.s7(http(503, 10), BASE).minMet()).isTrue();
        assertThat(ScenarioJudge.s7(http(503, 10), BASE).idealMet()).isTrue();
        assertThat(ScenarioJudge.s7(http(500, 10), BASE).idealMet()).isFalse();
        assertThat(ScenarioJudge.s7(http(500, 10), BASE).minMet()).isTrue();
        assertThat(ScenarioJudge.s7(HANG, BASE).minMet()).isFalse();
    }

    @Test
    @DisplayName("REQ-077: S0 은 응답이 있으면 최소, <500 이면 이상, 응답이 없으면 RED")
    void s0NoResponseIsRed() {
        assertThat(ScenarioJudge.s0(http(200, 30)).minMet()).isTrue();
        assertThat(ScenarioJudge.s0(http(200, 30)).idealMet()).isTrue();
        assertThat(ScenarioJudge.s0(http(500, 30)).idealMet()).isFalse();
        assertThat(ScenarioJudge.s0(HANG).minMet()).isFalse();
        assertThat(ScenarioJudge.s0(http(200, 30)).evidence()).startsWith("status=200 (30ms");
    }

    @Test
    @DisplayName("REQ-117: S8 은 응답이면 최소, 응답 & HTTP 상태 < 500 이면 이상")
    void s8Judgement() {
        assertThat(ScenarioJudge.s8(http(200, 4000), BASE).minMet()).isTrue();
        assertThat(ScenarioJudge.s8(http(200, 4000), BASE).idealMet()).isTrue();
        assertThat(ScenarioJudge.s8(http(500, 100), BASE).minMet()).isTrue();
        assertThat(ScenarioJudge.s8(http(500, 100), BASE).idealMet()).isFalse();
        assertThat(ScenarioJudge.s8(HANG, BASE).minMet()).isFalse();
        assertThat(ScenarioJudge.s8(HANG, BASE).idealMet()).isFalse();
        assertThat(ScenarioJudge.s8(http(200, 4000), BASE).evidence()).startsWith("status=200 (4000ms");
    }
}
