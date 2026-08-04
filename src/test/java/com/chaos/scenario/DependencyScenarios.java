package com.chaos.scenario;

import static com.chaos.support.HttpProbe.awaitBaseline;
import static com.chaos.support.HttpProbe.probe;

import com.chaos.support.ChaosStack;
import com.chaos.support.ChaosTarget;
import com.chaos.support.Dependency;
import com.chaos.support.Faults;
import com.chaos.support.GapReport;
import com.chaos.support.HttpProbe;

/**
 * 어떤 의존성(DB/Kafka/Redis)에나 동일하게 적용되는 네트워크 장애 시나리오 묶음.
 * 대상 비종속 {@link Faults} API 덕분에 도메인만 바꿔 재사용한다.
 *
 * <p>각 시나리오는 "정상상태 → 주입 → 대응 관측 → 복구 → 복귀 확인" 골격을 따르고
 * verdict 를 {@link GapReport} 에 남긴다. red = 격차(발견)이지 테스트 실패가 아니다.
 */
public final class DependencyScenarios {

    private DependencyScenarios() {
    }

    /**
     * S1(down) / S2(latency) / S3(reset) / S5(recover) 를 순서대로 실행한다.
     *
     * @param domain 리포트에 기록할 도메인 라벨(DB/KAFKA/REDIS)
     */
    public static void runNetworkScenarios(ChaosStack stack, ChaosTarget target,
                                           Dependency dependency, String domain,
                                           HttpProbe.Result baseline) {
        String base = stack.baseUri();
        String ep = target.dbEndpoint();
        Faults faults = stack.faults(dependency);
        int baseStatus = baseline.status();

        // S1: 의존성 다운 — 유한 시간 내 응답(무한 hang 금지), 이상=503 명시적 degrade
        faults.down();
        HttpProbe.Result s1 = probe(base, ep, 15);
        GapReport.add(new GapReport.Cell(target.name(), domain, "S1 down",
                s1.responded(), s1.status() == 503, s1.evidence(baseline)));
        faults.recover();
        awaitBaseline(base, ep, baseStatus, 30);

        // S2: 지연 +3s — 상한 시간 내 종료, 이상=타임아웃으로 빠른 실패
        faults.latency(3000);
        HttpProbe.Result s2 = probe(base, ep, 40);
        GapReport.add(new GapReport.Cell(target.name(), domain, "S2 latency+3s",
                s2.responded(), s2.responded() && s2.status() >= 500, s2.evidence(baseline)));
        faults.clearToxics();
        awaitBaseline(base, ep, baseStatus, 30);

        // S3: 커넥션 리셋 — 깔끔한 에러 또는 재시도, 무한 hang 금지
        faults.resetPeer();
        HttpProbe.Result s3 = probe(base, ep, 15);
        GapReport.add(new GapReport.Cell(target.name(), domain, "S3 reset",
                s3.responded(), s3.isHttpStatus() && s3.status() < 500, s3.evidence(baseline)));
        faults.clearToxics();
        awaitBaseline(base, ep, baseStatus, 30);

        // S5: 일시 장애 후 복구 — 복구 후 정상 복귀
        faults.down();
        probe(base, ep, 10); // degraded 상태 통과
        faults.recover();
        boolean recovered = awaitBaseline(base, ep, baseStatus, 30);
        GapReport.add(new GapReport.Cell(target.name(), domain, "S5 recover",
                recovered, recovered,
                recovered ? "복구 후 status=" + baseStatus + " 복귀" : "30s 내 복구 실패"));
    }
}
