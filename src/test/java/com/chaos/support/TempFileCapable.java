package com.chaos.support;

/**
 * temp-file 병리 능력. PostgreSQL 만 구현(대용량 정렬로 디스크 spill 유발).
 * MySQL 어댑터는 이 인터페이스를 구현하지 않아 오호출이 컴파일타임에 방지된다.
 */
public interface TempFileCapable {

    /**
     * work_mem 를 넘는 정렬로 임시 파일 사용을 유발한다.
     *
     * @return 쿼리가 정상 수행되면 true
     */
    boolean fillTempFiles() throws Exception;
}
