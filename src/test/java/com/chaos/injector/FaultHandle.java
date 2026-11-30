package com.chaos.injector;

/** 주입된 장애 1건. close 가 원복이며 멱등이다. 원복 실패는 {@link RestoreFailedException}. */
public interface FaultHandle extends AutoCloseable {

    /** 주입 직후 장애가 실제로 걸렸는가. */
    Verification verifyActive();

    @Override
    void close();
}
