package com.chaos.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * 단일 치환 문법(설계 5.2): {@code ${env:NAME[:-default]}}, {@code ${chaos.<var>}}, 이스케이프 {@code $${}.
 * 그 밖의 중괄호(예: {@code {{.State.Paused}}})는 문자 그대로 둔다.
 */
public final class Substitution {

    /** argv 에서 허용하는 ${chaos.*} 변수. */
    public static final List<String> ARGV_VARS = List.of(
            "dep.container", "dep.host", "dep.port", "service.container", "service.port", "fault.ms", "fault.kbps",
            "fault.workers", "fault.bytes", "fault.pct", "fault.activeMb", "fault.cleanMb", "run.id", "stack.id",
            "db.kind");

    /** 서비스 변수(서비스가 있는 스택에서만 값이 있다). */
    public static final List<String> SERVICE_VARS = List.of("service.container", "service.port");

    /**
     * 장애·의존성 범위 변수(stack 범위 훅에서는 쓸 수 없다). fault.* 는 장애 argv 에서만 값이 있다.
     * db.kind 는 스택 범위라 여기에 없다(3단계 설계 5.1).
     */
    public static final List<String> DEP_VARS = List.of("dep.container", "dep.host", "dep.port", "fault.ms", "fault.kbps",
            "fault.workers", "fault.bytes", "fault.pct", "fault.activeMb", "fault.cleanMb");

    /** service.env 전용 변수. */
    public static final List<String> ENV_VARS = List.of("target.profile");

    /** payloadTemplate 전용 변수. */
    public static final List<String> PAYLOAD_VARS = List.of("uuid", "now");

    private Substitution() {
    }

    /** 문자열 안의 ${...} 토큰 본문 목록(이스케이프 제외). */
    public static List<String> tokens(String s) {
        List<String> out = new ArrayList<>();
        scan(s, body -> {
            out.add(body);
            return "";
        });
        return out;
    }

    /** ${chaos.x} 를 vars.get(x) 로 바꾼다(키는 "chaos." 접두사 제외). 미정의면 IllegalArgumentException. */
    public static String apply(String s, Map<String, String> vars) {
        return scan(s, body -> {
            if (!body.startsWith("chaos.")) {
                throw new IllegalArgumentException("치환할 수 없는 토큰: ${" + body + "}");
            }
            String v = vars.get(body.substring("chaos.".length()));
            if (v == null) {
                throw new IllegalArgumentException("정의되지 않은 변수: ${" + body + "}");
            }
            return v;
        });
    }

    /** argv 원소마다 {@link #apply} 한다. */
    public static List<String> chaosVars(List<String> argv, Map<String, String> vars) {
        return argv.stream().map(a -> apply(a, vars)).toList();
    }

    /** 치환을 허용하지 않는 필드: ${…} 가 있으면 IllegalArgumentException, $${ 는 ${ 로 푼다(설계 5.2 이스케이프는 전 필드). */
    public static String literal(String s) {
        return scan(s, body -> {
            throw new IllegalArgumentException("이 필드는 치환을 허용하지 않는다: ${" + body + "} (문자 그대로 쓰려면 $${)");
        });
    }

    /** ${env:NAME[:-default]} 를 env 로 바꾼다. 값도 기본값도 없으면 IllegalArgumentException. */
    public static String env(String s, Map<String, String> env) {
        return scan(s, body -> {
            if (!body.startsWith("env:")) {
                throw new IllegalArgumentException("이 필드에서 허용되지 않은 치환: ${" + body + "}");
            }
            String spec = body.substring("env:".length());
            int sep = spec.indexOf(":-");
            String name = sep < 0 ? spec : spec.substring(0, sep);
            String value = env.get(name);
            if (value != null && !value.isEmpty()) {
                return value;
            }
            if (sep < 0) {
                throw new IllegalArgumentException("환경변수 " + name + " 가 없고 기본값도 없다");
            }
            return spec.substring(sep + 2);
        });
    }

    private static String scan(String s, UnaryOperator<String> replacer) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            if (s.startsWith("$${", i)) {
                sb.append("${");
                i += 3;
            } else if (s.startsWith("${", i)) {
                int end = s.indexOf('}', i + 2);
                if (end < 0) {
                    throw new IllegalArgumentException("닫히지 않은 ${ : " + s);
                }
                sb.append(replacer.apply(s.substring(i + 2, end)));
                i = end + 1;
            } else {
                sb.append(s.charAt(i++));
            }
        }
        return sb.toString();
    }
}
