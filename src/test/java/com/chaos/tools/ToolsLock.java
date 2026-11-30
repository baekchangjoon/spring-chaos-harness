package com.chaos.tools;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** scripts/tools.lock(key=value) 읽기 — 도구 버전·체크섬의 유일한 출처(REQ-084). */
public final class ToolsLock {

    private ToolsLock() {
    }

    public static Map<String, String> load(Path root) {
        Map<String, String> m = new LinkedHashMap<>();
        try {
            for (String line : Files.readAllLines(root.resolve("scripts/tools.lock"))) {
                String l = line.strip();
                if (l.isEmpty() || l.startsWith("#")) {
                    continue;
                }
                int eq = l.indexOf('=');
                m.put(l.substring(0, eq), l.substring(eq + 1));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return m;
    }

    public static String pumbaTcImage(Path root) {
        return load(root).get("pumba.tcImage");
    }
}
