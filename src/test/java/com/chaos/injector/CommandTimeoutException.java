package com.chaos.injector;

/** command 주입기의 명령이 제한 시간 안에 끝나지 않음(자손까지 강제 종료됨). */
public class CommandTimeoutException extends RuntimeException {
    public CommandTimeoutException(String message) {
        super(message);
    }
}
