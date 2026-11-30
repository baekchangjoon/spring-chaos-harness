package com.chaos.injector;

import com.chaos.config.Wiring;
import com.chaos.support.Dependency;
import eu.rekawek.toxiproxy.Proxy;
import java.util.Map;
import java.util.Optional;
import org.testcontainers.containers.Network;

/** 스택 기동 후 주입기가 읽는 정보. */
public interface StackContext {

    /** role = service / db / kafka / redis / 추가 alias. 없으면 IllegalArgumentException. */
    String containerId(String role);

    Optional<Proxy> proxy(Dependency dep);

    Wiring wiring(Dependency dep);

    Network network();

    String runId();

    /** command 주입기용 ${chaos.*} 변수(dep.container, dep.host, dep.port, service.container, run.id). */
    Map<String, String> vars(Dependency dep);
}
