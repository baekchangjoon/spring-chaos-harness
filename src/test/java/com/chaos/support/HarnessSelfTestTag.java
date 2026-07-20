package com.chaos.support;

import java.lang.annotation.*;
import org.junit.jupiter.api.Tag;

/** 하니스 자체 정확성(장애 주입/복구 감지). 게이트 대상 — 항상 green이어야 함. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Tag("HarnessSelfTest")
public @interface HarnessSelfTestTag {
}
