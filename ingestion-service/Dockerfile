# syntax=docker/dockerfile:1
# Build context: repo root. Build: docker build -f ingestion-service/Dockerfile -t reconguard/ingestion:dev .

FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY gradlew ./
COPY gradle/ ./gradle/
COPY settings.gradle build.gradle ./
COPY common/ common/
COPY ingestion-service/ ingestion-service/
# settings.gradle includes every module; Gradle needs their build scripts to configure the build
COPY reconciliation-engine/build.gradle reconciliation-engine/build.gradle
COPY ai-diagnostic-worker/build.gradle ai-diagnostic-worker/build.gradle
RUN mkdir -p e2e-tests && chmod +x gradlew
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew :ingestion-service:bootJar -x test --no-daemon \
 && cp "$(ls ingestion-service/build/libs/*.jar | grep -v -- '-plain.jar')" /workspace/app.jar \
 && cd /workspace && java -Djarmode=layertools -jar app.jar extract --destination /workspace/extracted

FROM eclipse-temurin:21-jre-alpine AS runtime
RUN addgroup -S -g 1001 spring && adduser -S -u 1001 -G spring spring
WORKDIR /app
COPY --from=build --chown=spring:spring /workspace/extracted/dependencies/ ./
COPY --from=build --chown=spring:spring /workspace/extracted/spring-boot-loader/ ./
COPY --from=build --chown=spring:spring /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=spring:spring /workspace/extracted/application/ ./

ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0"
EXPOSE 8081
USER spring
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
  CMD wget -q -O /dev/null http://127.0.0.1:8081/actuator/health || exit 1
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
