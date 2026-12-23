# syntax=docker/dockerfile:1.7
# Shared multi-stage image for Spring Boot services and gateway (local/dev compose --profile services).
# BuildKit executes the `build` and `runtime-base` stages once and shares them across all targets.

FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY . .
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp -T 1C -DskipTests package

FROM eclipse-temurin:21.0.8_9-jre AS runtime-base
WORKDIR /app
RUN apt-get update \
    && apt-get upgrade -y \
    && apt-get install --no-install-recommends -y curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system spring \
    && useradd --system --gid spring spring

FROM runtime-base
ARG MODULE_PATH
ARG SERVICE_NAME
ARG SERVICE_PORT=8080
COPY --from=build /workspace/${MODULE_PATH}/target/${SERVICE_NAME}-1.0.0-SNAPSHOT.jar /app/app.jar
USER spring:spring
ENV PORT=${SERVICE_PORT}
EXPOSE ${SERVICE_PORT}
HEALTHCHECK --interval=10s --timeout=3s --start-period=60s --retries=18 \
    CMD curl -fsS http://localhost:${PORT}/actuator/health/readiness || exit 1
ENTRYPOINT ["sh", "-c", "exec java -Xms96m -Xmx256m -XX:MaxRAMPercentage=75 -jar /app/app.jar"]
