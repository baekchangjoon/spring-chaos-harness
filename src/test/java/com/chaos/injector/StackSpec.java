package com.chaos.injector;

import com.chaos.config.Wiring;
import com.chaos.support.Dependency;
import org.testcontainers.containers.GenericContainer;

/** 스택 기동 전 주입기가 기여하는 수단. 배선은 설정이 정하므로 읽기 전용이다. */
public interface StackSpec {

    /** 같은 네트워크에 alias 로 붙는 추가 컨테이너. test-run 라벨이 자동으로 붙는다. */
    void addContainer(GenericContainer<?> container, String alias);

    void serviceEnv(String key, String value);

    void serviceCapAdd(String capability);

    void serviceBind(String hostPath, String containerPath);

    Wiring wiring(Dependency dep);
}
