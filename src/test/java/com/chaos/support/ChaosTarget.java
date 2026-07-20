package com.chaos.support;

/**
 * 대상 서비스 1개를 서술하는 불변 값 객체.
 *
 * <p>DB 자격증명은 Testcontainers DB 컨테이너의 것을 사용하므로(서비스는 env 오버라이드로
 * 그 계정에 접속) 여기에 두지 않는다.
 *
 * @param name             서비스 식별명
 * @param db               DB 종류(MySQL/PostgreSQL)
 * @param schema           DB/스키마명
 * @param profile          SPRING_PROFILES_ACTIVE (tainted=docker, petclinic=mysql)
 * @param port             서비스 HTTP 포트
 * @param healthPath       health 엔드포인트
 * @param baselineReadPath 정상상태 검증용 read 엔드포인트
 * @param needsKafka       Kafka 보조 의존성 필요 여부
 * @param needsRedis       Redis 보조 의존성 필요 여부
 * @param redisHostKey     Redis host env 키(부트 버전별 상이)
 * @param redisPortKey     Redis port env 키
 * @param needsDiaryStub   diary(HTTP) 의존 더미 처리 여부
 * @param image            서비스 이미지 태그(사전 빌드)
 * @param dbEndpoint       DB 를 실제로 건드리는 GET 엔드포인트(시나리오 자극용).
 *                         business GET 이 seed/auth 를 요구하는 서비스는 /actuator/health
 *                         (DataSourceHealthIndicator 가 DB 검증 쿼리를 수행)로 대체.
 */
public record ChaosTarget(
        String name,
        DbKind db,
        String schema,
        String profile,
        int port,
        String healthPath,
        String baselineReadPath,
        boolean needsKafka,
        boolean needsRedis,
        String redisHostKey,
        String redisPortKey,
        boolean needsDiaryStub,
        String image,
        String dbEndpoint) {

    public String jdbcScheme() {
        return db == DbKind.POSTGRES ? "postgresql" : "mysql";
    }

    public int dbPort() {
        return db == DbKind.POSTGRES ? 5432 : 3306;
    }
}
