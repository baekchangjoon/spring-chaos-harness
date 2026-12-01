package com.chaos.config;

/**
 * 주입기가 도는 self-test 종류(2단계 설계 6.10). INFRA = 서비스 없는 인프라 스택, SERVICE = 서비스 스택의 의존성
 * 장애, RESOURCE = 서비스 스택의 자원 장애(3단계 설계 5.10, ResourceInjectorSelfTest).
 */
public enum SelfTestMode { INFRA, SERVICE, RESOURCE }
