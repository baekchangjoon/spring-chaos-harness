package com.chaos.injector;

import com.chaos.support.Dependency;
import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.model.Toxic;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import java.io.IOException;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Toxiproxy 주입기. 프록시·컨테이너는 스택 소유이고 이 주입기는 toxic·enable 만 조작한다(설계 5.3).
 * DOWN_REFUSE = 프록시 비활성(연결 거부), DOWN_BLACKHOLE = timeout toxic 0(연결은 되나 무응답).
 */
public class ToxiproxyInjector implements FaultInjector {

    private final String name;
    private StackContext ctx;

    public ToxiproxyInjector(String name) {
        this.name = name;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public InjectionPoint injectionPoint() {
        return InjectionPoint.NETWORK_PROXY;
    }

    /**
     * 명시 지원 집합(3단계 설계 5.1). 새 FaultKind 를 자동으로 지원한다고 광고하지 않게 열거한다 —
     * CALL_ERROR(앱 내부)·CPU_SATURATE·MEM_PRESSURE(서비스 자원)는 프록시로 만들 수 없다.
     */
    public static final Set<FaultKind> SUPPORTED = java.util.Collections.unmodifiableSet(EnumSet.of(
            FaultKind.DOWN_REFUSE, FaultKind.DOWN_BLACKHOLE, FaultKind.LATENCY, FaultKind.RESET, FaultKind.TIMEOUT,
            FaultKind.BANDWIDTH));

    @Override
    public Set<FaultKind> supported(Dependency dep) {
        return EnumSet.copyOf(SUPPORTED);
    }

    @Override
    public String unit() {
        return "TCP 스트림(프록시)";
    }

    @Override
    public void onStackStarted(StackContext ctx) {
        this.ctx = ctx;
    }

    private Proxy proxy(Dependency dep) {
        if (ctx == null) {
            throw new IllegalStateException("스택이 기동되지 않았다");
        }
        return ctx.proxy(dep).orElseThrow(() -> new IllegalStateException(dep + " 프록시가 없다"));
    }

    @Override
    public FaultHandle inject(FaultSpec spec) {
        if (!supported(spec.dependency()).contains(spec.kind())) {
            throw new UnsupportedFaultException(name, spec.kind(), spec.dependency());
        }
        Proxy p = proxy(spec.dependency());
        String toxicName = "chaos-" + spec.kind().name().toLowerCase();
        io(() -> {
            switch (spec.kind()) {
                case DOWN_REFUSE -> p.disable();
                case DOWN_BLACKHOLE -> p.toxics().timeout(toxicName, ToxicDirection.DOWNSTREAM, 0);
                case TIMEOUT -> p.toxics().timeout(toxicName, ToxicDirection.DOWNSTREAM, spec.param("ms"));
                case LATENCY -> p.toxics().latency(toxicName, ToxicDirection.DOWNSTREAM, spec.param("ms"));
                case RESET -> p.toxics().resetPeer(toxicName, ToxicDirection.DOWNSTREAM, 0);
                case BANDWIDTH -> p.toxics().bandwidth(toxicName, ToxicDirection.DOWNSTREAM, spec.param("kbps"));
                default -> throw new UnsupportedFaultException(name, spec.kind(), spec.dependency());
            }
        });
        return new FaultHandle() {
            private boolean closed;

            @Override
            public Verification verifyActive() {
                if (spec.kind() == FaultKind.DOWN_REFUSE) {
                    return enabled(p) ? Verification.INACTIVE : Verification.ACTIVE;
                }
                return toxics(p).stream().anyMatch(t -> t.getName().equals(toxicName))
                        ? Verification.ACTIVE : Verification.INACTIVE;
            }

            @Override
            public void close() {
                if (closed) {
                    return;
                }
                try {
                    io(() -> {
                        for (Toxic t : p.toxics().getAll()) {
                            t.remove();
                        }
                        p.enable();
                    });
                } catch (RuntimeException e) {
                    throw new RestoreFailedException("Toxiproxy 원복 실패: " + spec, e);
                }
                closed = true;
            }
        };
    }

    @Override
    public Verification verifyClean(Dependency dep) {
        Proxy p = proxy(dep);
        return enabled(p) && toxics(p).isEmpty() ? Verification.INACTIVE : Verification.ACTIVE;
    }

    /** 이 클라이언트가 enable/disable 한 상태(스택 소유 프록시는 이 주입기만 조작한다). */
    private static boolean enabled(Proxy p) {
        return p.isEnabled();
    }

    private static List<? extends Toxic> toxics(Proxy p) {
        try {
            return p.toxics().getAll();
        } catch (IOException e) {
            throw new IllegalStateException("Toxiproxy toxic 조회 실패", e);
        }
    }

    private interface IoAction {
        void run() throws IOException;
    }

    private static void io(IoAction a) {
        try {
            a.run();
        } catch (IOException e) {
            throw new IllegalStateException("Toxiproxy 조작 실패", e);
        }
    }
}
