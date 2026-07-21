package com.chaos.support;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/** PostgreSQL SQL 병리 어댑터(락/데드락/temp-file). */
public final class PgSqlFaults extends SqlFaults implements TempFileCapable {

    public PgSqlFaults(ConnectionFactory connections) {
        super(connections);
    }

    @Override
    protected String onConflictIgnore() {
        return "ON CONFLICT (id) DO NOTHING";
    }

    @Override
    protected void setLockTimeout(Connection c, int seconds) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute("SET lock_timeout = '" + (seconds * 1000) + "ms'");
        }
    }

    @Override
    public boolean fillTempFiles() throws Exception {
        ensureProbeTable();
        try (Connection c = connections.get(); Statement st = c.createStatement()) {
            st.execute("SET work_mem = '64kB'");
            // work_mem 를 넘는 대용량 정렬 → 디스크 temp file spill
            st.execute("SELECT count(*) FROM ("
                    + "SELECT g FROM generate_series(1, 500000) g ORDER BY md5(g::text)) x");
            return true;
        }
    }
}
