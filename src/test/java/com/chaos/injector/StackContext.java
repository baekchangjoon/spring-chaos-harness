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

    /** 스택이 가진 의존성(DB 는 항상, REDIS·KAFKA 는 대상에 있을 때). */
    default java.util.Set<Dependency> dependencies() {
        return java.util.Set.of(Dependency.DB);
    }

    /** 스택 고유 ID(보조 컨테이너 라벨 chaos.stack 값). */
    default String stackId() {
        return "";
    }

    /** 대상 서비스 이름. 서비스 없는 스택이면 null. */
    default String targetName() {
        return null;
    }

    /** command 주입기용 ${chaos.*} 변수(dep.container, dep.host, dep.port, service.container, run.id). */
    Map<String, String> vars(Dependency dep);
}
