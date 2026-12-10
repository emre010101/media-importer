# syntax=docker/dockerfile:1.7

FROM eclipse-temurin:25-jdk-noble AS build

WORKDIR /build
RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl unzip \
    && rm -rf /var/lib/apt/lists/*

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw
COPY src/ src/
RUN ./mvnw -B -ntp -DskipTests package

FROM eclipse-temurin:25-jre-noble AS runtime

ARG APP_UID=1000
ARG APP_GID=1000

RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl \
    && rm -rf /var/lib/apt/lists/* \
    && if ! getent group "${APP_GID}" >/dev/null; then groupadd --gid "${APP_GID}" importer; fi \
    && if ! getent passwd "${APP_UID}" >/dev/null; then \
        useradd --uid "${APP_UID}" --gid "${APP_GID}" --home-dir /app \
            --shell /usr/sbin/nologin --no-create-home importer; \
    fi \
    && mkdir -p /app /data /media \
    && chown -R "${APP_UID}:${APP_GID}" /app /data /media

WORKDIR /app
COPY --from=build --chown=${APP_UID}:${APP_GID} /build/target/media-importer.jar /app/media-importer.jar
COPY scripts/check-storage.sh /app/check-storage.sh

ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50 -XX:+UseSerialGC -Xss512k --enable-native-access=ALL-UNNAMED -Djava.io.tmpdir=/tmp"
ENV TZ=UTC

USER ${APP_UID}:${APP_GID}
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD curl -fsS http://127.0.0.1:8080/actuator/health || exit 1

ENTRYPOINT ["java", "-jar", "/app/media-importer.jar"]
