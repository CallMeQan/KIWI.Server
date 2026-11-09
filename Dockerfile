FROM gradle:9.7.1-jdk25-alpine AS build
USER root
WORKDIR /build
ENV GRADLE_USER_HOME=/home/gradle/.gradle
RUN mkdir -p "$GRADLE_USER_HOME"

# Copy build and run dependencies
COPY build.gradle settings.gradle ./
RUN --mount=type=cache,target=/home/gradle/.gradle,sharing=locked \
    gradle --no-daemon dependencies

# installing dist
COPY src/ src/
RUN --mount=type=cache,target=/home/gradle/.gradle,sharing=locked \
    gradle --no-daemon installDist

FROM eclipse-temurin:25-jre-alpine AS run
WORKDIR /app

COPY --from=build /build/build/install/kiwi-server/ /app/kiwi-server/

COPY db/migration/ /app/kiwi-server/db/migration/

COPY docker/entrypoint.sh /usr/local/bin/entrypoint

RUN addgroup -S kiwi \
 && adduser -S -G kiwi kiwi \
 && chmod +x /usr/local/bin/entrypoint \
 && mkdir -p /app/uploads \
 && touch /app/.env \
 && chown -R kiwi:kiwi /app

ENV KIWI_UPLOAD_DIR=/app/uploads
EXPOSE 8081
VOLUME ["/app/uploads"]

HEALTHCHECK --interval=15s --timeout=5s --start-period=20s --retries=5 \
    CMD wget -q --spider "http://127.0.0.1:${KIWI_PORT:-8081}/api/health"

USER kiwi
ENTRYPOINT ["/usr/local/bin/entrypoint"]
