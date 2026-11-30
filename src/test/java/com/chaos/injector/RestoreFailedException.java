package com.chaos.injector;

/** 원복 실패 — 이후 시나리오로 전이되지 않도록 실행 단위를 중단시킨다. */
public class RestoreFailedException extends RuntimeException {
    public RestoreFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
