# petclinic 런타임 이미지.
# spring-petclinic 레포에는 앱 Dockerfile 이 없고, `spring-boot:build-image`(buildpacks)는
# Boot 4.0.0 플러그인의 "'username' must not be null" 오류로 실패한다. 따라서 jar 를 먼저
# 빌드한 뒤 이 Dockerfile 로 이미지화한다. 빌드 컨텍스트에 app.jar 가 있어야 한다.
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY app.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
