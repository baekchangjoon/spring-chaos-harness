package com.chaos.support;

import java.lang.annotation.*;
import org.junit.jupiter.api.Tag;

/** 대상 서비스 카오스 시나리오(red 허용, non-gating). */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Tag("DbChaos")
public @interface DbChaos {
}
