package com.chaos.support;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * DB-native SQL 병리 주입(noisia식). 서비스 스키마에 의존하지 않도록 전용 probe 테이블
 * {@code chaos_lock_probe(id)} 을 만들어 그 위에서 락/데드락을 유발한다.
 *
 * <p>모든 연결은 DB 직결(네트워크 장애 무관)로 결정적 순서로 조작한다.
 */
public abstract class SqlFaults {

    protected final ConnectionFactory connections;

    protected SqlFaults(ConnectionFactory connections) {
        this.connections = connections;
    }

    @FunctionalInterface
    public interface ConnectionFactory {
        Connection get() throws SQLException;
    }

    /** probe 테이블과 행(1,2) 보장. */
    public void ensureProbeTable() throws SQLException {
        try (Connection c = connections.get(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS chaos_lock_probe (id INT PRIMARY KEY, v INT)");
            st.execute("INSERT INTO chaos_lock_probe(id, v) VALUES (1, 0) "
                    + onConflictIgnore());
            st.execute("INSERT INTO chaos_lock_probe(id, v) VALUES (2, 0) "
                    + onConflictIgnore());
        }
    }

    protected abstract String onConflictIgnore();

    /**
     * probe 행(id=1)에 배타적 락을 보유하는 side 트랜잭션을 연다.
     * 반환 {@link AutoCloseable} 을 close 하면 롤백·해제된다.
     */
    public AutoCloseable holdRowLock(int id) throws SQLException {
        Connection holder = connections.get();
        try {
            holder.setAutoCommit(false);
            try (Statement st = holder.createStatement()) {
                st.execute("SELECT id FROM chaos_lock_probe WHERE id = " + id + " FOR UPDATE");
            }
        } catch (SQLException e) {
            closeQuietly(holder); // closeable 반환 전 실패 시 커넥션 누수 방지
            throw e;
        }
        return () -> {
            try {
                holder.rollback();
            } finally {
                holder.close();
            }
        };
    }

    /**
     * probe 행에서 지정 락 대기 타임아웃으로 {@code SELECT ... FOR UPDATE} 를 시도한다.
     * 락이 보유 중이면 타임아웃 예외가 나야 한다.
     *
     * @return 락 대기로 인해 예외(타임아웃/락)가 발생하면 true
     */
    public boolean blockedByLock(int id, int lockTimeoutSeconds) {
        try (Connection c = connections.get()) {
            c.setAutoCommit(false);
            setLockTimeout(c, lockTimeoutSeconds);
            try (Statement st = c.createStatement()) {
                st.execute("SELECT id FROM chaos_lock_probe WHERE id = " + id + " FOR UPDATE");
            }
            c.rollback();
            return false; // 획득 성공 = 블록되지 않음
        } catch (SQLException e) {
            return true; // 타임아웃/락 대기 실패 = 블록됨
        }
    }

    protected abstract void setLockTimeout(Connection c, int seconds) throws SQLException;

    /**
     * 지정 테이블에 배타 락을 보유하는 side 연결을 연다(S6 서비스-레벨 락 경합).
     * PG: 트랜잭션 내 {@code LOCK TABLE ... ACCESS EXCLUSIVE}. close 시 해제된다.
     */
    public AutoCloseable holdTableLock(String table) throws SQLException {
        Connection c = connections.get();
        try {
            beginTableLock(c, table);
        } catch (SQLException e) {
            closeQuietly(c); // closeable 반환 전 실패 시 커넥션 누수 방지
            throw e;
        }
        return () -> {
            try {
                endTableLock(c);
            } finally {
                c.close();
            }
        };
    }

    protected void beginTableLock(Connection c, String table) throws SQLException {
        c.setAutoCommit(false);
        try (Statement st = c.createStatement()) {
            // 홀더가 락 획득에 무한 대기하지 않도록 유계(서비스가 in-flight 락을 쥔 드문 경우 대비).
            st.execute("SET lock_timeout = '10s'");
            st.execute("LOCK TABLE " + table + " IN ACCESS EXCLUSIVE MODE");
        }
    }

    protected void endTableLock(Connection c) throws SQLException {
        c.rollback();
    }

    /**
     * 두 트랜잭션이 상호 반대 순서로 두 행을 잠가 데드락을 유발한다(엔진 무관).
     * 데드락 감지는 자동이며 한쪽 트랜잭션이 예외로 abort 된다.
     *
     * @return 한쪽 트랜잭션이 데드락으로 종료되면 true
     */
    public boolean induceDeadlock() throws Exception {
        ensureProbeTable();
        Connection a = connections.get();
        Connection b;
        try {
            b = connections.get();
        } catch (SQLException e) {
            closeQuietly(a); // 두 번째 커넥션 확보 실패 시 첫 커넥션 누수 방지
            throw e;
        }
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            a.setAutoCommit(false);
            b.setAutoCommit(false);
            update(a, 1); // A 가 행1 잠금
            update(b, 2); // B 가 행2 잠금
            var fa = pool.submit(() -> victim(a, 2)); // A 가 행2 요청
            var fb = pool.submit(() -> victim(b, 1)); // B 가 행1 요청 → 데드락
            return fa.get(20, java.util.concurrent.TimeUnit.SECONDS)
                    | fb.get(20, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
            safeRollback(a);
            safeRollback(b);
            closeQuietly(a); // a.close() 예외가 b.close() 를 막지 않도록 격리
            closeQuietly(b);
        }
    }

    private static void closeQuietly(Connection c) {
        try {
            c.close();
        } catch (SQLException ignored) {
            // best-effort
        }
    }

    private static void update(Connection c, int id) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.executeUpdate("UPDATE chaos_lock_probe SET v = v + 1 WHERE id = " + id);
        }
    }

    private static boolean victim(Connection c, int id) {
        try {
            update(c, id);
            return false; // 성공 = 상대가 abort 된 뒤 진행
        } catch (SQLException e) {
            return true; // 데드락 victim
        }
    }

    private static void safeRollback(Connection c) {
        try {
            c.rollback();
        } catch (SQLException ignored) {
            // best-effort
        }
    }
}
