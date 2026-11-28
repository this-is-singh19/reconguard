# syntax=docker/dockerfile:1
# Build context: repo root. Build: docker build -f reconciliation-engine/Dockerfile -t reconguard/engine:dev .
# The engine depends on :ai-diagnostic-worker, so that module's sources are copied too.

FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY gradlew ./
COPY gradle/ ./gradle/
COPY settings.gradle build.gradle ./
COPY common/ common/
COPY reconciliation-engine/ reconciliation-engine/
COPY ai-diagnostic-worker/ ai-diagnostic-worker/
COPY ingestion-service/build.gradle ingestion-service/build.gradle
RUN mkdir -p e2e-tests && chmod +x gradlew
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew :reconciliation-engine:bootJar -x test --no-daemon \
 && cp "$(ls reconciliation-engine/build/libs/*.jar | grep -v -- '-plain.jar')" /workspace/app.jar \
 && cd /workspace && java -Djarmode=layertools -jar app.jar extract --destination /workspace/extracted

FROM eclipse-temurin:21-jre-alpine AS runtime
RUN addgroup -S -g 1001 spring && adduser -S -u 1001 -G spring spring
WORKDIR /app
COPY --from=build --chown=spring:spring /workspace/extracted/dependencies/ ./
COPY --from=build --chown=spring:spring /workspace/extracted/spring-boot-loader/ ./
COPY --from=build --chown=spring:spring /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=spring:spring /workspace/extracted/application/ ./

ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0"
EXPOSE 8080
USER spring
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
  CMD wget -q -O /dev/null http://127.0.0.1:8080/actuator/health || exit 1
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
