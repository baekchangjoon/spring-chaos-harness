package com.chaos.config;

import com.chaos.injector.FaultKind;
import java.util.Map;
import java.util.Optional;

/** 명령 주입기. faults 는 모든 FaultKind 를 담는다. Optional.empty() = unsupported. */
public record CommandInjectorConfig(Map<FaultKind, Optional<FaultCommandConfig>> faults) implements InjectorConfig {
}
