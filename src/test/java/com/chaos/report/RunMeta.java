package com.chaos.report;

import java.util.List;

/** 리포트 실행 메타(build/chaos/&lt;runId&gt;/meta.json). */
public record RunMeta(String runId, String configPath, String harnessSha, List<String> skipped) {
}
