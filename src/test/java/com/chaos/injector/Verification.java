package com.chaos.injector;

/** 주입 상태 확인 결과. UNVERIFIED = 주입기가 확인 수단을 갖지 않음(예: verify 없는 command). */
public enum Verification { ACTIVE, INACTIVE, UNVERIFIED }
