package com.chaos.config;

import java.util.List;

/** command 주입기의 prepare/cleanup 훅. STACK 은 1회, DEPENDENCY 는 스택의 의존성마다 1회 실행한다. */
public record HookConfig(Scope scope, List<String> argv) {

    public enum Scope { STACK, DEPENDENCY }
}
