# =============================================================================
# Multi-stage Dockerfile for transaction-service.
#  * stage 1 (build): run the protoc codegen + Maven package on JDK 21.
#  * stage 2 (run):   slim JRE image running the fat jar.
# Exposes 8083 (HTTP) and 9093 (gRPC).
# =============================================================================

# ---- Build stage ----
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace

# Warm the dependency cache first (layer caching when only sources change).
COPY pom.xml .
RUN mvn -q -B -e -DskipTests dependency:go-offline || true

# Copy sources (including vendored protos) and build the fat jar.
COPY src ./src
RUN mvn -q -B -DskipTests package

# ---- Runtime stage ----
FROM eclipse-temurin:21-jre-jammy AS runtime
WORKDIR /app

# Run as a non-root user.
RUN useradd --system --uid 10001 appuser
USER appuser

COPY --from=build /workspace/target/securebank-transaction-service-*.jar app.jar

# HTTP + gRPC ports.
EXPOSE 8083 9093

# Virtual threads are enabled in config; nothing extra needed on the JVM line.
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
