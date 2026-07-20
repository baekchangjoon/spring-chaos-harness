package com.chaos.support;

import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.model.Toxic;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import java.io.IOException;

/**
 * DB 접근 경로(Toxiproxy)에 네트워크 장애를 주입한다.
 * 모든 주입은 코드로 명시적 on/off 하여 결정적이다.
 */
public class Faults {

    private final Proxy proxy;

    Faults(Proxy proxy) {
        this.proxy = proxy;
    }

    /** DB 다운: 프록시 비활성 → 신규/기존 연결 실패. */
    public void dbDown() {
        wrap(() -> proxy.disable());
    }

    /** 복구: 토식 제거 + 프록시 활성. */
    public void dbRecover() {
        clearToxics();
        wrap(() -> proxy.enable());
    }

    /** 지연: 다운스트림에 ms 지연 추가. */
    public void dbLatency(long ms) {
        wrap(() -> proxy.toxics().latency("latency", ToxicDirection.DOWNSTREAM, ms));
    }

    /** 커넥션 리셋: 진행 중 연결을 TCP RST로 종료. */
    public void dbResetPeer() {
        wrap(() -> proxy.toxics().resetPeer("reset", ToxicDirection.DOWNSTREAM, 0));
    }

    /** 타임아웃: 지정 시간 후 연결을 정지(데이터 전달 중단). */
    public void dbTimeout(long ms) {
        wrap(() -> proxy.toxics().timeout("timeout", ToxicDirection.DOWNSTREAM, ms));
    }

    /** 대역폭 제한: KB/s로 처리율 제한(풀 고갈 유도용). */
    public void dbBandwidthLimit(long kbps) {
        wrap(() -> proxy.toxics().bandwidth("bandwidth", ToxicDirection.DOWNSTREAM, kbps));
    }

    /** 모든 토식 제거(프록시 활성 상태 유지). */
    public void clearToxics() {
        try {
            for (Toxic t : proxy.toxics().getAll()) {
                t.remove();
            }
        } catch (IOException e) {
            throw new IllegalStateException("toxic 제거 실패", e);
        }
    }

    private interface IoAction {
        void run() throws IOException;
    }

    private static void wrap(IoAction action) {
        try {
            action.run();
        } catch (IOException e) {
            throw new IllegalStateException("Toxiproxy 조작 실패", e);
        }
    }
}
