package com.chaos.support;

/**
 * 대상 서비스 1개를 서술하는 불변 값 객체.
 *
 * @param name            서비스 식별명
 * @param db              DB 종류(MySQL/PostgreSQL)
 * @param schema          DB/스키마명
 * @param dbUser          docker 프로파일 DB 계정
 * @param dbPassword      docker 프로파일 DB 비밀번호
 * @param port            서비스 HTTP 포트
 * @param healthPath      health 엔드포인트(기본 /actuator/health)
 * @param baselineReadPath 정상상태 검증용 read 엔드포인트
 * @param needsKafka      Kafka 보조 의존성 필요 여부
 * @param needsRedis      Redis 보조 의존성 필요 여부
 * @param redisHostKey    Redis host env 키(버전별 상이)
 * @param redisPortKey    Redis port env 키
 * @param needsDiaryStub  diary(HTTP) WireMock 스텁 필요 여부
 * @param image           서비스 이미지 태그(사전 빌드)
 */
public record ChaosTarget(
        String name,
        DbKind db,
        String schema,
        String dbUser,
        String dbPassword,
        int port,
        String healthPath,
        String baselineReadPath,
        boolean needsKafka,
        boolean needsRedis,
        String redisHostKey,
        String redisPortKey,
        boolean needsDiaryStub,
        String image) {

    public String jdbcScheme() {
        return db == DbKind.POSTGRES ? "postgresql" : "mysql";
    }

    public int dbPort() {
        return db == DbKind.POSTGRES ? 5432 : 3306;
    }
}
