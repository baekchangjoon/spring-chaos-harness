# syntax=docker/dockerfile:1.7
# analytics + ChaosBlade 1.8.2 변형(3단계 설계 5.7, spike 기록 §2). ChaosBlade JVM attach 는 JDK 가 필요해(JRE 에는 jdk.attach 없음)
# 런타임을 대상 JRE 와 같은 메이저(Java 23)의 JDK 로 바꾼다 — 비교 시 교란 요인이므로 S0 으로 무장애 응답을 따로 잰다.
# 앱 소스는 바꾸지 않는다. 체크섬·다이제스트는 scripts/tools.lock 과 같아야 한다(ToolsLockTest).
ARG BASE_IMAGE
FROM ${BASE_IMAGE} AS base

FROM eclipse-temurin:23-jdk@sha256:83177670e43c17769a5402a60601545318e45e63adf634fb5022340e516cded4
ARG TARGETARCH
ARG CB_VERSION=1.8.2
ARG CB_SHA_arm64=ea330a5f4cd6e2b3be822123aa18cf4069cdf694c74463ec61ba0eb472cef3fd
ARG CB_SHA_amd64=6416d9165d0745a78ebdd85d8e5774c074e7c03a8b67dbf5859c6de1baaaf09a
WORKDIR /app
COPY --from=base /app/app.jar app.jar
ADD https://github.com/chaosblade-io/chaosblade/releases/download/v${CB_VERSION}/chaosblade-${CB_VERSION}-linux_${TARGETARCH}.tar.gz /tmp/cb.tgz
RUN set -eu; \
    case "${TARGETARCH}" in arm64) sha="${CB_SHA_arm64}" ;; amd64) sha="${CB_SHA_amd64}" ;; *) echo "unsupported arch ${TARGETARCH}"; exit 1 ;; esac; \
    echo "${sha}  /tmp/cb.tgz" | sha256sum -c -; \
    mkdir -p /opt/chaosblade; tar xzf /tmp/cb.tgz -C /opt/chaosblade --strip-components=1; rm /tmp/cb.tgz
EXPOSE 8086
ENTRYPOINT ["java", "-jar", "app.jar"]
