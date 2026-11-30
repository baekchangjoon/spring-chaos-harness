package com.chaos.support;

import java.lang.annotation.*;
import org.junit.jupiter.api.Tag;

/** 컨테이너 없이 도는 단위 테스트. 게이트 대상 — 항상 green이어야 함. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Tag("Unit")
public @interface Unit {
}
