# syntax=docker/dockerfile:1.7
# community + Chaos Monkey for Spring Boot 2.7.2 변형(3단계 설계 5.7, spike 기록 §2). 앱 소스는 바꾸지 않는다 —
# 기본 이미지의 app.jar 를 PropertiesLauncher 로 띄우고 추가 jar 를 loader.path 로 읽힌다.
# CM4SB 메이저는 Boot 메이저에 묶인다(Boot 2.7). tainted 이미지는 appuser 로 실행되므로 --chmod=755 다 — 644 는 자동 생성된
# 디렉터리에도 적용돼 jar 를 읽지 못하고 CM4SB 가 조용히 빠진 채 기동한다(actuator 404).
# 체크섬은 scripts/tools.lock 과 같아야 한다(ToolsLockTest).
ARG BASE_IMAGE
FROM ${BASE_IMAGE}
ADD --chmod=755 --checksum=sha256:da37a312edf4bd58c8f397297d8a60271945787442b730f252f4a4240fbc9c06 \
    https://repo1.maven.org/maven2/de/codecentric/chaos-monkey-spring-boot/2.7.2/chaos-monkey-spring-boot-2.7.2.jar /app/chaos-lib/
ADD --chmod=755 --checksum=sha256:f3e56f47462f750338aa039c5d32c3f9e8d5b8ce52f42dce639c56d1d83b92bd \
    https://repo1.maven.org/maven2/org/springframework/spring-instrument/5.3.31/spring-instrument-5.3.31.jar /app/chaos-lib/
ENTRYPOINT ["java", "-cp", "app.jar", "-Dloader.path=/app/chaos-lib", "org.springframework.boot.loader.PropertiesLauncher"]
