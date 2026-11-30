package com.chaos.selftest;

import com.chaos.injector.FaultHandle;
import com.chaos.injector.FaultInjector;
import com.chaos.injector.FaultKind;
import com.chaos.injector.FaultSpec;
import com.chaos.injector.InjectionPoint;
import com.chaos.injector.StackContext;
import com.chaos.injector.StackSpec;
import com.chaos.injector.UnsupportedFaultException;
import com.chaos.injector.Verification;
import com.chaos.support.Dependency;
import java.util.EnumSet;
import java.util.Set;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/** 테스트 전용 주입기: 확장점만 쓰고 장애는 주입하지 않는다(설정에 노출하지 않음). */
final class SidecarProbeInjector implements FaultInjector {

    static final String ALIAS = "probe-sidecar";

    private String seenServiceId;

    String seenServiceId() {
        return seenServiceId;
    }

    @Override
    public String name() {
        return "sidecar-probe";
    }

    @Override
    public InjectionPoint injectionPoint() {
        return InjectionPoint.CONTAINER_NETNS;
    }

    @Override
    public Set<FaultKind> supported(Dependency dep) {
        return EnumSet.noneOf(FaultKind.class);
    }

    @Override
    public void customize(StackSpec spec) {
        spec.addContainer(new GenericContainer<>(DockerImageName.parse("alpine:3.20")).withCommand("sleep", "600"), ALIAS);
        spec.serviceEnv("CHAOS_SIDECAR", "1");
    }

    @Override
    public void onStackStarted(StackContext ctx) {
        seenServiceId = ctx.containerId("service");
    }

    @Override
    public FaultHandle inject(FaultSpec spec) {
        throw new UnsupportedFaultException(name(), spec.kind(), spec.dependency());
    }

    @Override
    public Verification verifyClean(Dependency dep) {
        return Verification.INACTIVE;
    }
}
