package com.chaos;

import static com.chaos.support.HttpProbe.awaitBaseline;
import static com.chaos.support.HttpProbe.probe;

import com.chaos.support.ChaosScenario;
import com.chaos.support.ChaosStack;
import com.chaos.support.ChaosTarget;
import com.chaos.support.GapReport;
import com.chaos.support.HttpProbe;
import com.chaos.support.InstanceFaults;
import com.chaos.support.Targets;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * 인스턴스 장애 시나리오 — EC2 인스턴스 장애를 <b>컨테이너 레벨로 근사</b>한다.
 *
 * <p>한계: 프로세스 프리즈·급사·재기동은 재현하지만 AZ 단절이나 EBS 성능 저하는 재현하지
 * 못한다(그 수준은 AWS FIS 영역, 이 하니스 범위 밖).
 *
 * <ul>
 *   <li>I1 freeze — SIGSTOP 상당. 요청이 무응답이 되는지, 해제 후 살아나는지.</li>
 *   <li>I2 kill+restart — 급사 후 재기동 시 정상 복귀까지 걸리는 시간.</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InstanceFaultScenarioTest {

    static List<ChaosTarget> targets() {
        return List.of(Targets.DIARY, Targets.AUTH_USER, Targets.PETCLINIC);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("targets")
    @ChaosScenario
    void scenarios(ChaosTarget t) {
        try (ChaosStack stack = ChaosStack.forTarget(t)) {
            stack.start();
            String base = stack.baseUri();
            String ep = t.dbEndpoint();
            InstanceFaults instance = stack.instanceFaults();

            HttpProbe.Result baseline = probe(base, ep, 10);
            Assumptions.assumeTrue(baseline.responded(), t.name() + " baseline 확립 실패");

            // I1: 프로세스 프리즈 — 무응답이 되어야 정상 관측. 해제 후 복귀해야 한다.
            instance.freeze();
            HttpProbe.Result frozen = probe(base, ep, 10);
            instance.unfreeze();
            boolean recoveredFromFreeze = awaitBaseline(base, ep, baseline.status(), 60);
            GapReport.add(new GapReport.Cell(t.name(), "INSTANCE", "I1 freeze",
                    recoveredFromFreeze, recoveredFromFreeze && !frozen.responded(),
                    "프리즈 중 " + (frozen.responded() ? "status=" + frozen.status() : "무응답")
                            + ", 해제 후 " + (recoveredFromFreeze ? "60s 내 복귀" : "복귀 실패")));

            // I2: 급사 후 재기동 — 재기동만으로 정상 복귀하는지(상태 유실·부팅 실패 관측)
            instance.kill();
            long t0 = System.nanoTime();
            instance.restart();
            // 재시작하면 Docker 가 호스트 포트를 새로 할당하므로 base URI 를 다시 읽어야 한다.
            String baseAfterRestart = stack.baseUri();
            boolean recoveredFromKill = awaitBaseline(baseAfterRestart, ep, baseline.status(), 120);
            long recoverMs = (System.nanoTime() - t0) / 1_000_000;
            GapReport.add(new GapReport.Cell(t.name(), "INSTANCE", "I2 kill+restart",
                    recoveredFromKill, recoveredFromKill && recoverMs < 60_000,
                    recoveredFromKill ? "재기동 후 " + recoverMs + "ms 만에 복귀" : "120s 내 복귀 실패"));
        }
    }

    @AfterAll
    void writeReport() {
        GapReport.write(Path.of("docs/resilience-gap-report.md"));
    }
}
