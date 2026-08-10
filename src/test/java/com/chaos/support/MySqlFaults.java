package com.chaos.support;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * MySQL SQL 병리 어댑터(락/데드락). temp-file 병리는 PG 전용이므로
 * {@link TempFileCapable} 을 구현하지 않는다(오호출 컴파일타임 방지).
 */
public final class MySqlFaults extends SqlFaults {

    public MySqlFaults(ConnectionFactory connections) {
        super(connections);
    }

    @Override
    protected String onConflictIgnore() {
        return "ON DUPLICATE KEY UPDATE id = id";
    }

    @Override
    protected void setLockTimeout(Connection c, int seconds) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute("SET SESSION innodb_lock_wait_timeout = " + Math.max(1, seconds));
        }
    }

    // MySQL 은 LOCK TABLES 가 비트랜잭셔널 — autocommit 상태에서 잡고 UNLOCK TABLES 로 해제.
    @Override
    protected void beginTableLock(Connection c, String table) throws SQLException {
        c.setAutoCommit(true);
        try (Statement st = c.createStatement()) {
            st.execute("LOCK TABLES " + table + " WRITE");
        }
    }

    @Override
    protected void endTableLock(Connection c) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute("UNLOCK TABLES");
        }
    }
}
