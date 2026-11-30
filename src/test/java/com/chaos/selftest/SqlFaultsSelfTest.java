package com.chaos.selftest;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.ChaosStack;
import com.chaos.support.HarnessSelfTestTag;
import com.chaos.support.MySqlFaults;
import com.chaos.support.PgSqlFaults;
import com.chaos.support.SqlFaults;
import com.chaos.support.DbKind;
import com.chaos.support.TempFileCapable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** REQ-005: DB-native SQL 병리 주입 정확성(엔진별). */
@HarnessSelfTestTag
class SqlFaultsSelfTest {

    @Test
    @DisplayName("REQ-005: PG 행 락/데드락/temp-file 주입")
    void pgSqlFaults() throws Exception {
        try (ChaosStack stack = ChaosStack.infraOnly(DbKind.POSTGRES, null)) {
            stack.start();
            SqlFaults sql = stack.sqlFaults();
            assertThat(sql).isInstanceOf(PgSqlFaults.class);
            sql.ensureProbeTable();

            // 행 락: 보유 중이면 다른 트랜잭션이 블록됨
            try (AutoCloseable ignored = sql.holdRowLock(1)) {
                assertThat(sql.blockedByLock(1, 2)).as("락 보유 중 블록").isTrue();
            }
            assertThat(sql.blockedByLock(1, 2)).as("락 해제 후 획득").isFalse();

            // 데드락
            assertThat(sql.induceDeadlock()).as("PG 데드락 유발").isTrue();

            // temp-file (PG 전용)
            assertThat(((TempFileCapable) sql).fillTempFiles()).as("PG temp-file").isTrue();
        }
    }

    @Test
    @DisplayName("REQ-005: MySQL 행 락/데드락, temp-file 미지원 계약")
    void mysqlSqlFaults() throws Exception {
        // temp-file capability 컴파일타임 부재(오호출 방지)
        assertThat(TempFileCapable.class.isAssignableFrom(MySqlFaults.class))
                .as("MySqlFaults 는 TempFileCapable 미구현").isFalse();

        try (ChaosStack stack = ChaosStack.infraOnly(DbKind.MYSQL, null)) {
            stack.start();
            SqlFaults sql = stack.sqlFaults();
            assertThat(sql).isInstanceOf(MySqlFaults.class);
            sql.ensureProbeTable();

            try (AutoCloseable ignored = sql.holdRowLock(1)) {
                assertThat(sql.blockedByLock(1, 2)).as("락 보유 중 블록").isTrue();
            }
            assertThat(sql.blockedByLock(1, 2)).as("락 해제 후 획득").isFalse();

            assertThat(sql.induceDeadlock()).as("MySQL 데드락 유발").isTrue();
        }
    }
}
