package com.chaos.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.Tag;

/** 서비스 스택 self-test(2단계 설계 6.10). 기본 게이트(test)에는 포함하지 않고 serviceSelfTest 태스크로만 돈다. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Tag("ServiceSelfTest")
public @interface ServiceSelfTestTag {
}
