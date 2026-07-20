package com.chaos.support;

import java.lang.annotation.*;
import org.junit.jupiter.api.Tag;

/** 정상상태 확립(배선 정확성). 게이트 대상 — 실패 시 빌드 red. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Tag("Precondition")
public @interface Precondition {
}
