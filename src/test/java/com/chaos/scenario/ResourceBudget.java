package com.chaos.scenario;

import java.util.Optional;

/**
 * R2 점유량 계산(3단계 설계 5.3 4단계, REQ-119). 제한 1024MiB 에서 여유 H = 1024 − U0 가 256 미만이면 시도는
 * INVALID("제한 하 여유 부족")다. 아니면 bytes = round(0.6 × H) MiB, activeMb = round(U0 + 0.6 × bytes),
 * cleanMb = round(U0 + 0.3 × bytes). 반올림은 half-up, MB = MiB 다.
 *
 * @param bytes    추가로 점유할 바이트(반올림한 MiB × 1,048,576)
 * @param activeMb 장애 확인 임계값(MiB)
 * @param cleanMb  원복 확인 임계값(MiB)
 */
public record ResourceBudget(long bytes, long activeMb, long cleanMb) {

    public static final long LIMIT_MB = 1024;
    public static final long MIN_HEADROOM_MB = 256;
    static final long MIB = 1_048_576L;

    /** U0(제한 하 무부하 사용량, MiB)로 점유량을 계산한다. 여유가 256MiB 미만이면 empty. */
    public static Optional<ResourceBudget> of(long u0Mb) {
        long headroom = LIMIT_MB - u0Mb;
        if (headroom < MIN_HEADROOM_MB) {
            return Optional.empty();
        }
        long bytesMb = halfUpTenths(6 * headroom);
        return Optional.of(new ResourceBudget(bytesMb * MIB, u0Mb + halfUpTenths(6 * bytesMb),
                u0Mb + halfUpTenths(3 * bytesMb)));
    }

    /** x/10 을 half-up 반올림(정수 연산이라 부동소수 오차가 없다). x ≥ 0. */
    private static long halfUpTenths(long x) {
        return (x + 5) / 10;
    }

    /** 점유량(MiB). */
    public long bytesMb() {
        return bytes / MIB;
    }
}
