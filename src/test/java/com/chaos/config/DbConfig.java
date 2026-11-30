package com.chaos.config;

import com.chaos.support.DbKind;

/** @param lockTable S6 에서 배타 락을 걸 테이블. 없으면 S6 은 N/A. */
public record DbConfig(DbKind kind, String schema, String lockTable) {

    public String jdbcScheme() {
        return kind == DbKind.POSTGRES ? "postgresql" : "mysql";
    }

    public int port() {
        return kind == DbKind.POSTGRES ? 5432 : 3306;
    }
}
