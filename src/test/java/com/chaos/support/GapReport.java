package com.chaos.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 복원력 격차 리포트 수집기(REQ-008). 서비스×시나리오 verdict 를 모아 Markdown 매트릭스로 쓴다.
 * verdict=red 는 실패가 아니라 발견(격차)이다.
 */
public final class GapReport {

    /** @param minMet 최소 합격 신호(유한 시간 응답·복구) 충족 여부. */
    public record Cell(String service, String scenario, boolean minMet, boolean idealMet, String evidence) {
        public String verdict() {
            return minMet ? "pass" : "red";
        }
    }

    private static final List<Cell> CELLS = Collections.synchronizedList(new ArrayList<>());

    private GapReport() {
    }

    public static void add(Cell cell) {
        CELLS.add(cell);
    }

    public static synchronized void write(Path out) {
        StringBuilder sb = new StringBuilder();
        sb.append("# 복원력 격차 리포트 (resilience gap report)\n\n");
        sb.append("> 자동 생성(REQ-008). `red` = DB 장애에 대한 서비스 대응 미비(발견), `pass` = 최소 합격 신호 충족.\n");
        sb.append("> 최소 합격 = 유한 시간 내 응답(무한 hang 없음) + 복구 후 정상 복귀. 이상 = 503/degraded 등 명시적 대응.\n\n");
        sb.append("| 서비스 | 시나리오 | verdict | 최소신호 | 이상신호 | 근거 |\n");
        sb.append("|---|---|---|---|---|---|\n");
        List<Cell> snapshot = new ArrayList<>(CELLS);
        for (Cell c : snapshot) {
            sb.append("| ").append(c.service())
              .append(" | ").append(c.scenario())
              .append(" | ").append(c.verdict())
              .append(" | ").append(c.minMet() ? "✅" : "❌")
              .append(" | ").append(c.idealMet() ? "✅" : "—")
              .append(" | ").append(c.evidence().replace("|", "/"))
              .append(" |\n");
        }
        long red = snapshot.stream().filter(c -> !c.minMet()).count();
        sb.append("\n합계: ").append(snapshot.size()).append("개 셀, red ").append(red).append("개(격차).\n");
        try {
            Files.createDirectories(out.getParent());
            Files.writeString(out, sb.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
