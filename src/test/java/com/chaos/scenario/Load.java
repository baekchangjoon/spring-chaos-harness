package com.chaos.scenario;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 하니스 밖에서 관측한 서비스 컨테이너 부하(`docker stats --no-stream`, 3단계 설계 5.4).
 *
 * @param cpuPct CPU 사용률(제한 대비 %, docker stats CPUPerc)
 * @param memMb  메모리 사용량(MiB, docker stats MemUsage 의 앞부분)
 */
public record Load(double cpuPct, long memMb) {

    private static final Pattern PCT = Pattern.compile("^\\s*([0-9]+(?:\\.[0-9]+)?)\\s*%\\s*$");
    private static final Pattern SIZE = Pattern.compile("^\\s*([0-9]+(?:\\.[0-9]+)?)\\s*([kKMG]i?B|B)\\s*$");

    /**
     * docker stats 의 CPUPerc("98.5%")·MemUsage("700MiB / 1GiB") 문자열을 파싱한다. 컨테이너 시작 직후의 "--" 나 빈 값,
     * 형식 밖 값이면 empty 다(오류로 끝내지 않는다 — 호출자가 관측 불가로 처리한다).
     */
    public static Optional<Load> parse(String cpuPerc, String memUsage) {
        if (cpuPerc == null || memUsage == null) {
            return Optional.empty();
        }
        Matcher c = PCT.matcher(cpuPerc);
        int slash = memUsage.indexOf('/');
        Matcher m = SIZE.matcher(slash < 0 ? memUsage : memUsage.substring(0, slash));
        if (!c.matches() || !m.matches()) {
            return Optional.empty();
        }
        return Optional.of(new Load(Double.parseDouble(c.group(1)), toMib(Double.parseDouble(m.group(1)), m.group(2))));
    }

    private static long toMib(double v, String unit) {
        double mib = switch (unit.toUpperCase(Locale.ROOT)) {
            case "B" -> v / (1024 * 1024);
            case "KIB", "KB" -> v / 1024;
            case "MIB", "MB" -> v;
            case "GIB", "GB" -> v * 1024;
            default -> throw new IllegalArgumentException(unit);
        };
        return Math.round(mib);
    }
}
