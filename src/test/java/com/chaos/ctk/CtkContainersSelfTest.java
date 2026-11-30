package com.chaos.ctk;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.ChaosStack;
import com.chaos.support.HarnessSelfTestTag;
import com.chaos.tools.ToolsLock;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;

/** REQ-097: 가설이 깨진(deviated) 실험도 컨테이너가 정상 종료하고 저널을 꺼낼 수 있다. */
@HarnessSelfTestTag
class CtkContainersSelfTest {

    static final Path ROOT = Path.of(System.getProperty("user.dir")).toAbsolutePath();

    @TempDir
    Path tmp;

    @Test
    @DisplayName("REQ-097: 실패하는 실험도 저널을 꺼낼 수 있다")
    void journalCopiedWhenExperimentDeviates() throws Exception {
        Files.writeString(tmp.resolve("x.json"), """
                {"version":"1.0.0","title":"t","description":"d",
                 "steady-state-hypothesis":{"title":"h","probes":[{"type":"probe","name":"p","tolerance":200,
                   "provider":{"type":"http","url":"http://localhost:1/","timeout":2}}]},
                 "method":[],"rollbacks":[]}
                """);
        tmp.toFile().setReadable(true, false);
        tmp.resolve("x.json").toFile().setReadable(true, false);
        try (Network net = Network.newNetwork();
             GenericContainer<?> c = CtkContainers.create(net, tmp, "x.json", ToolsLock.load(ROOT).get("ctk.image"),
                     ChaosStack.RUN_ID)) {
            c.start();
            Path out = tmp.resolve("journal.json");
            c.copyFileFromContainer(CtkContainers.JOURNAL, out.toString());
            assertThat(Files.readString(out)).contains("\"status\"");
        }
    }
}
