package com.chaos.image;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;

/** 외부 명령(git, docker, sh) 실행 결과. */
public record Proc(int exit, String out) {

    public static Proc run(Path dir, List<String> argv) {
        return run(dir, argv, java.util.Map.of());
    }

    public static Proc run(Path dir, List<String> argv, java.util.Map<String, String> env) {
        try {
            ProcessBuilder pb = new ProcessBuilder(argv).redirectErrorStream(true);
            pb.environment().putAll(env);
            if (dir != null) {
                pb.directory(dir.toFile());
            }
            Process p = pb.start();
            String out = new String(p.getInputStream().readAllBytes());
            return new Proc(p.waitFor(), out.trim());
        } catch (IOException e) {
            throw new UncheckedIOException("명령 실행 실패: " + argv, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    public boolean ok() {
        return exit == 0;
    }
}
