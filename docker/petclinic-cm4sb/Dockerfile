# syntax=docker/dockerfile:1.7
# petclinic + Chaos Monkey for Spring Boot 4.0.0 변형(2단계 설계 6.5). 앱 소스는 바꾸지 않는다 —
# 기본 이미지의 app.jar 를 PropertiesLauncher 로 띄우고 추가 jar 를 loader.path 로 읽힌다.
# spring-boot-restclient·http-client 는 CM4SB POM 에서 provided 이지만 클래스 검사 단계에서 필요하다(spike 기록).
# 체크섬은 scripts/tools.lock 과 같아야 한다(ToolsLockTest).
ARG BASE_IMAGE
FROM ${BASE_IMAGE}
ADD --checksum=sha256:ff2688a052f0c14a1d1c26bc8803bae173f87f97e7f57f96bed23b2cbd343531 \
    https://repo1.maven.org/maven2/de/codecentric/chaos-monkey-spring-boot/4.0.0/chaos-monkey-spring-boot-4.0.0.jar /app/chaos-lib/
ADD --checksum=sha256:4a93d46d1007e39c9f39365fd6e369382c0013b21009b4b1360d0c01abfc98ac \
    https://repo1.maven.org/maven2/org/springframework/spring-instrument/7.0.1/spring-instrument-7.0.1.jar /app/chaos-lib/
ADD --checksum=sha256:c8d8cde9fdc1f10fb614509da361ffecb1a84d664f5600affbd60d42ce1be610 \
    https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-restclient/4.0.0/spring-boot-restclient-4.0.0.jar /app/chaos-lib/
ADD --checksum=sha256:416707634ed732cedc295f91935d7adeee1a4d351724fab6913683ae011d1dab \
    https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-http-client/4.0.0/spring-boot-http-client-4.0.0.jar /app/chaos-lib/
ENTRYPOINT ["java", "-cp", "app.jar", "-Dloader.path=/app/chaos-lib", "org.springframework.boot.loader.launch.PropertiesLauncher"]
