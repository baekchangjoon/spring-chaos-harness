package com.chaos.docs;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.Unit;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 문서가 참조하는 Gradle 태스크·테스트 클래스/메서드가 실재하는지 점검한다(REQ-055).
 * 스캔 범위는 README, db-chaos-guide, 요구사항명세의 "추적 매트릭스"·"기존 REQ 개정" 절이다.
 * specs/plans(역사 기록)와 자동 생성물은 보지 않는다. {@code doc-drift:ignore} 가 있는 줄은 건너뛴다.
 */
@Unit
class DocDriftTest {

    static final Path ROOT = Path.of(System.getProperty("user.dir")).toAbsolutePath();
    static final Pattern GRADLE = Pattern.compile("\\./gradlew((?:\\s+[A-Za-z][\\w]*)+)");
    static final Pattern TEST_REF = Pattern.compile("`([A-Z]\\w*Test)(?:#(\\w+))?(?:\\[[^\\]`]*\\])?`");
    static final Set<String> GRADLE_DEFAULTS = Set.of("test", "build", "clean", "dependencies", "compileTestJava",
            "testClasses", "tasks", "help");

    /** 스캔할 (파일, 절 제목 필터). 필터가 null 이면 파일 전체. */
    static List<Map.Entry<Path, List<String>>> scope() {
        List<String> tables = List.of("## 추적 매트릭스", "## 기존 REQ 개정");
        return List.of(
                Map.entry(ROOT.resolve("README.md"), List.of()),
                Map.entry(ROOT.resolve("docs/db-chaos-guide.md"), List.of()),
                Map.entry(ROOT.resolve("docs/superpowers/requirements/2026-07-20-spring-chaos-harness-requirements.md"), tables),
                Map.entry(ROOT.resolve("docs/superpowers/requirements/2026-11-30-config-injector-requirements.md"), tables),
                Map.entry(ROOT.resolve("docs/superpowers/requirements/2026-11-30-tool-comparison-requirements.md"), tables),
                Map.entry(ROOT.resolve("docs/tool-comparison/README.md"), List.of()));
    }

    static Set<String> gradleTasks() {
        Set<String> names = new HashSet<>(GRADLE_DEFAULTS);
        Path f = ROOT.resolve("build/chaos/gradle-tasks.txt");
        try {
            if (Files.exists(f)) {
                Files.readAllLines(f).stream().map(String::trim).filter(s -> !s.isEmpty()).forEach(names::add);
            } else {
                // IDE 단독 실행: build.gradle 의 tasks.register 로 대체(계획 개정 1 G-I8)
                System.err.println("경고: build/chaos/gradle-tasks.txt 없음 — build.gradle 에서 태스크 목록을 추정한다");
                Matcher m = Pattern.compile("tasks\\.register\\('(\\w+)'").matcher(Files.readString(ROOT.resolve("build.gradle")));
                while (m.find()) {
                    names.add(m.group(1));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return names;
    }

    /** 테스트 단순 이름 → FQCN. */
    static Map<String, String> testIndex() {
        Map<String, String> idx = new HashMap<>();
        Path src = ROOT.resolve("src/test/java");
        try (Stream<Path> s = Files.walk(src)) {
            s.filter(p -> p.toString().endsWith(".java")).forEach(p -> {
                String rel = src.relativize(p).toString().replace('/', '.');
                String fqcn = rel.substring(0, rel.length() - ".java".length());
                idx.put(fqcn.substring(fqcn.lastIndexOf('.') + 1), fqcn);
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return idx;
    }

    /** text 에서 위반 목록을 낸다. */
    static List<String> scan(String text, String file, Set<String> tasks, Map<String, String> index) {
        List<String> v = new ArrayList<>();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.contains("doc-drift:ignore")) {
                continue;
            }
            Matcher g = GRADLE.matcher(line);
            while (g.find()) {
                for (String t : g.group(1).trim().split("\\s+")) {
                    if (!tasks.contains(t)) {
                        v.add(file + ":" + (i + 1) + " 없는 Gradle 태스크: " + t);
                    }
                }
            }
            Matcher r = TEST_REF.matcher(line);
            while (r.find()) {
                String cls = r.group(1);
                String method = r.group(2);
                String fqcn = index.get(cls);
                if (fqcn == null) {
                    v.add(file + ":" + (i + 1) + " 없는 테스트 클래스: " + cls);
                } else if (method != null && !hasMethod(fqcn, method)) {
                    v.add(file + ":" + (i + 1) + " 없는 테스트 메서드: " + cls + "#" + method);
                }
            }
        }
        return v;
    }

    static boolean hasMethod(String fqcn, String method) {
        try {
            Class<?> c = Class.forName(fqcn);
            return Arrays.stream(c.getDeclaredMethods()).map(Method::getName).anyMatch(method::equals);
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /** 절 필터가 있으면 그 절(다음 ## 제목 전까지)만 남긴다. */
    static String sections(String text, List<String> headings) {
        if (headings.isEmpty()) {
            return text;
        }
        StringBuilder sb = new StringBuilder();
        boolean in = false;
        for (String line : text.split("\n", -1)) {
            if (line.startsWith("## ")) {
                in = headings.stream().anyMatch(line::startsWith);
            }
            sb.append(in ? line : "").append('\n'); // 줄 번호 유지
        }
        return sb.toString();
    }

    @Test
    @DisplayName("REQ-055: 문서가 참조하는 Gradle 태스크·테스트가 실재한다")
    void referencesExist() throws IOException {
        Set<String> tasks = gradleTasks();
        Map<String, String> idx = testIndex();
        List<String> v = new ArrayList<>();
        for (var e : scope()) {
            v.addAll(scan(sections(Files.readString(e.getKey()), e.getValue()), ROOT.relativize(e.getKey()).toString(), tasks, idx));
        }
        assertThat(v).isEmpty();
    }

    @Test
    @DisplayName("REQ-055: 없는 태스크·테스트 참조를 검출한다")
    void detectsMissingTask() {
        List<String> v = scan("""
                실행: `./gradlew fooBar`
                테스트: `HarnessSelfTest#noSuchMethod`, `NopeTest`
                무시: ./gradlew legacyTask <!-- doc-drift:ignore -->
                """, "README.md", gradleTasks(), testIndex());
        assertThat(v).hasSize(3).anyMatch(x -> x.contains("fooBar"))
                .anyMatch(x -> x.contains("noSuchMethod")).anyMatch(x -> x.contains("NopeTest"));
    }

    @Test
    @DisplayName("REQ-058: README 가 command 주입기의 신뢰 경계를 명시한다")
    void readmeStatesTrustBoundary() throws IOException {
        String readme = Files.readString(ROOT.resolve("README.md"));
        assertThat(readme).contains("신뢰 경계").contains("argv");
    }

    // ------------------------------------------------------------ 2단계 비교 문서(REQ-095·102·105)

    static final List<String> NOTE_SECTIONS = List.of("설치·권한", "아키텍처", "원복 방식·책임 주체", "조용한 실패",
            "BLACKHOLE 실패 단계", "지연 중 커넥션 점유", "실측 지표");
    static final List<String> NOTE_TOOLS = List.of("Toxiproxy", "tc + iptables", "Pumba", "ChaosBlade network",
            "ChaosBlade JVM", "Chaos Monkey for Spring Boot", "docker pause", "Chaos Toolkit");

    @Test
    @DisplayName("REQ-102: usage-notes 는 도구 8개마다 필수 항목 7개를 절로 갖는다")
    void usageNotesHaveRequiredSections() throws IOException {
        String text = Files.readString(ROOT.resolve("docs/tool-comparison/usage-notes.md"));
        String[] parts = text.split("\n## ");
        for (String tool : NOTE_TOOLS) {
            String part = Arrays.stream(parts).filter(x -> x.startsWith(tool)).findFirst().orElse(null);
            assertThat(part).as("도구 절: " + tool).isNotNull();
            for (String sec : NOTE_SECTIONS) {
                assertThat(part).as(tool + " 의 '" + sec + "'").contains("\n### " + sec + "\n");
            }
        }
    }

    static final Pattern CELL_KEY = Pattern.compile("`([a-z0-9-]+\\|(?:proxied|direct|n/a)\\|[A-Z]+\\|[a-z0-9-]+\\|[SKI][0-9b]+)`");

    @Test
    @DisplayName("REQ-105: 선택 가이드가 인용한 셀 키는 비교 저장소에 실재한다")
    void selectionGuideCitesExistingCells() throws IOException {
        String text = Files.readString(ROOT.resolve("docs/tool-comparison/selection-guide.md"));
        Set<String> keys = new HashSet<>();
        com.chaos.report.CellStore.load(ROOT.resolve("docs/reports/compare-cells.json")).cells()
                .forEach(c -> keys.add(c.key()));
        Matcher m = CELL_KEY.matcher(text);
        List<String> cited = new ArrayList<>();
        while (m.find()) {
            cited.add(m.group(1));
        }
        assertThat(cited).as("인용한 셀이 있어야 한다").isNotEmpty();
        assertThat(cited).allSatisfy(k -> assertThat(keys).as("셀 키 " + k).contains(k));
    }

    @Test
    @DisplayName("REQ-095: 커밋된 matrix.md 는 커밋된 입력으로 렌더링한 결과와 같다")
    void matrixMatchesRender() throws IOException {
        assertThat(Files.readString(ROOT.resolve("docs/tool-comparison/matrix.md")))
                .isEqualTo(com.chaos.report.RenderComparisonCli.renderCommitted(ROOT));
    }
}
