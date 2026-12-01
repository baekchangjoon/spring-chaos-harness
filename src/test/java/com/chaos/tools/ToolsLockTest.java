package com.chaos.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.Unit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class ToolsLockTest {

    static final Path ROOT = Path.of(System.getProperty("user.dir")).toAbsolutePath();
    static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");

    static List<String> shas(Path f) throws IOException {
        List<String> out = new ArrayList<>();
        Matcher m = SHA.matcher(Files.readString(f));
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    @Test
    @DisplayName("REQ-084: Dockerfile·스크립트의 체크섬·다이제스트는 tools.lock 값과 같고 파일별 최소 개수를 채운다")
    void allPinsMatchLock() throws IOException {
        Map<String, String> lock = ToolsLock.load(ROOT);
        var values = lock.values().stream().map(v -> v.contains("@sha256:") ? v.substring(v.indexOf("@sha256:") + 8) : v)
                .toList();
        List<String> cm4sb = shas(ROOT.resolve("docker/petclinic-cm4sb/Dockerfile"));
        assertThat(cm4sb).hasSize(4).allMatch(values::contains);
        List<String> cbjvm = shas(ROOT.resolve("docker/petclinic-cbjvm/Dockerfile"));
        assertThat(cbjvm).hasSize(3).allMatch(values::contains);
        // 스크립트는 리터럴을 두지 않고 lock 을 읽는다
        try (Stream<Path> s = Files.list(ROOT.resolve("scripts"))) {
            for (Path p : s.filter(p -> p.toString().endsWith(".sh")).toList()) {
                assertThat(shas(p)).as(p + " 의 리터럴 체크섬").isEmpty();
            }
        }
        Path inj = ROOT.resolve("scripts/injectors");
        if (Files.isDirectory(inj)) {
            try (Stream<Path> s = Files.list(inj)) {
                for (Path p : s.toList()) {
                    assertThat(shas(p)).as(p + " 의 리터럴 체크섬").isEmpty();
                }
            }
        }
    }

    @Test
    @DisplayName("REQ-073/084: 스택 스윕이 쓰는 tc 이미지는 tools.lock 의 pumba.tcImage 다")
    void sweepUsesLockedTcImage() {
        assertThat(ToolsLock.pumbaTcImage(ROOT)).isEqualTo(ToolsLock.load(ROOT).get("pumba.tcImage"));
        assertThat(com.chaos.support.ChaosStack.pumbaTcImage()).isEqualTo(ToolsLock.pumbaTcImage(ROOT));
    }

    /** 3단계 자원 도구 키(REQ-133). 값은 Task 1 spike 에서 확인한 다이제스트·sha256 이다. */
    static final Map<String, String> PHASE3 = Map.of(
            "stressng.image", "alexeiled/stress-ng:latest@sha256:91f1313a67e3c8c23f3c75855019d01c4a43e2f872b099f720047f03309d8ad4",
            "pumba.stressImage", "ghcr.io/alexei-led/stress-ng:latest@sha256:6f5de54261666970ce98abb2d710b6337c44575cd31c5886c63745323a7c12a2",
            "temurin.jdk8.image", "eclipse-temurin:8-jdk@sha256:7b89c1ffc8dda7ddbff516ab62e9130261f3968b20443a930a3a11043e32f7b4",
            "temurin.jdk23.image", "eclipse-temurin:23-jdk@sha256:83177670e43c17769a5402a60601545318e45e63adf634fb5022340e516cded4",
            "cm4sb-2.7.2.jar.sha256", "da37a312edf4bd58c8f397297d8a60271945787442b730f252f4a4240fbc9c06",
            "cm4sb-3.2.2.jar.sha256", "30f260347d9ecfd9a912edd87296905d75f594e136188eddb5003b121069b604",
            "spring-instrument-5.3.31.jar.sha256", "f3e56f47462f750338aa039c5d32c3f9e8d5b8ce52f42dce639c56d1d83b92bd",
            "spring-instrument-6.2.1.jar.sha256", "e4a0094b9dc8f2cbba9fdcd1cc866b71dd478fa5b72545bb2a37a0490e6312b6");

    @Test
    @DisplayName("REQ-133: 자원 도구의 이미지·jar 가 tools.lock 에 고정되고(stress-ng·pumba stress 이미지는 별개 키) 스크립트는 lock 키로만 참조한다")
    void phase3PinsAndScriptReferences() throws IOException {
        Map<String, String> lock = ToolsLock.load(ROOT);
        PHASE3.forEach((k, v) -> assertThat(lock).as(k).containsEntry(k, v));
        assertThat(lock).doesNotContainEntry("stressng.image", lock.get("pumba.stressImage"));
        // 파일별 최소 lock 참조(파일 → 반드시 읽어야 하는 키). tainted 변형 Dockerfile 4개는 taintedVariantPins 가 본다.
        Map<String, List<String>> refs = Map.of(
                "scripts/fetch-tools.sh", List.of("stressng.image", "pumba.stressImage", "chaosblade.version"),
                "scripts/injectors/pumba-stress.sh", List.of("pumba.image", "pumba.stressImage"),
                "scripts/injectors/chaosblade-res.sh", List.of("chaosblade.version"));
        for (var e : refs.entrySet()) {
            String body = Files.readString(ROOT.resolve(e.getKey()));
            for (String key : e.getValue()) {
                assertThat(body).as(e.getKey() + " 가 lock " + key + " 를 읽는다").contains(key);
            }
        }
        for (String s : List.of("observe-load.sh", "shell-stress.sh", "stress-ng.sh", "chaosblade-res.sh",
                "pumba-stress.sh")) {
            Path p = ROOT.resolve("scripts/injectors/" + s);
            assertThat(p).as(s).isExecutable();
            assertThat(shas(p)).as(s + " 의 리터럴 체크섬").isEmpty();
        }
    }

    /** tainted 변형 Dockerfile 4개(3단계 설계 5.7, REQ-133) → 반드시 고정해야 하는 lock 키. ChaosBlade 는 두 아키텍처 모두. */
    static final Map<String, List<String>> TAINTED_VARIANTS = Map.of(
            "docker/community-cm4sb/Dockerfile", List.of("cm4sb-2.7.2.jar.sha256", "spring-instrument-5.3.31.jar.sha256"),
            "docker/analytics-cm4sb/Dockerfile", List.of("cm4sb-3.2.2.jar.sha256", "spring-instrument-6.2.1.jar.sha256"),
            "docker/community-cbjvm/Dockerfile", List.of("temurin.jdk8.image", "chaosblade.linux_arm64.sha256",
                    "chaosblade.linux_amd64.sha256"),
            "docker/analytics-cbjvm/Dockerfile", List.of("temurin.jdk23.image", "chaosblade.linux_arm64.sha256",
                    "chaosblade.linux_amd64.sha256"));

    @Test
    @DisplayName("REQ-133: tainted 변형 Dockerfile 4개의 체크섬·다이제스트는 정확히 그 lock 키 값이고, jar 는 ADD --chmod=755 로 넣는다")
    void taintedVariantPins() throws IOException {
        Map<String, String> lock = ToolsLock.load(ROOT);
        for (var e : TAINTED_VARIANTS.entrySet()) {
            Path f = ROOT.resolve(e.getKey());
            List<String> want = e.getValue().stream().map(k -> {
                String v = lock.get(k);
                assertThat(v).as(k).isNotNull();
                return v.contains("@sha256:") ? v.substring(v.indexOf("@sha256:") + 8) : v;
            }).toList();
            assertThat(shas(f)).as(e.getKey()).containsExactlyInAnyOrderElementsOf(want);
            String body = Files.readString(f);
            if (e.getKey().contains("cm4sb")) {
                // 644 는 자동 생성 디렉터리에도 적용돼 appuser 가 jar 를 못 읽고 CM4SB 가 조용히 빠진다(spike 기록 §2)
                assertThat(body.lines().filter(l -> l.startsWith("ADD "))).as(e.getKey())
                        .hasSize(2).allMatch(l -> l.contains("--chmod=755"));
            }
        }
    }
}
