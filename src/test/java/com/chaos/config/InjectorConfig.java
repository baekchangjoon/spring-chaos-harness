package com.chaos.config;

/** 주입기 설정. */
public sealed interface InjectorConfig permits ToxiproxyInjectorConfig, CommandInjectorConfig {
}
