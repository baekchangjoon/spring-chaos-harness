package com.chaos.injector;

/** 주입기가 지원하지 않는 장애 종류. */
public class UnsupportedFaultException extends RuntimeException {
    public UnsupportedFaultException(String injector, FaultKind kind, Object dep) {
        super(injector + " 은(는) " + dep + " 에 " + kind + " 를 지원하지 않는다");
    }
}
