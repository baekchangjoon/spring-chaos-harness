package com.chaos.report;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Chaos Toolkit 실험 결과(docs/reports/ctk-results.json, 설계 6.8). skipped 는 실행하지 않은 사유(없으면 null). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CtkResults(String runId, List<Experiment> experiments, String skipped) {

    /** status: completed|deviated|failed, residual: clean|active(실험 후 장애 잔존). */
    public record Experiment(String name, String status, long durationMs, boolean rolledBack, String residual) {
    }

    public static final List<String> EXPECTED = List.of("s2-cm4sb-latency", "s7-cm4sb-error", "s1-toxiproxy-down");
}
