
# CrowdSpark Backend - Multi-stage Docker build

# ---------- Stage 1: build ----------
FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /build

# Cache Maven dependencies
COPY .mvn/ .mvn/
COPY pom.xml ./
RUN mvn -B -q dependency:go-offline

COPY src ./src

# Build application without compiling or running tests
RUN mvn -B -q -Dmaven.test.skip=true clean package \
    && mv target/*.jar app.jar

# ---------- Stage 2: runtime ----------
FROM eclipse-temurin:21-jre-jammy
WORKDIR /app

# Install curl for health checks
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

# Render Secret Files and Firebase permissions
RUN groupadd --system spring \
    && (getent group 1000 || groupadd -g 1000 rendersecrets) \
    && useradd --system --gid spring --groups 1000 spring

COPY --from=build /build/app.jar ./app.jar
RUN chown spring:spring app.jar

USER spring

EXPOSE 8080 8081

# Spring Boot Actuator health check
HEALTHCHECK --interval=30s --timeout=5s --start-period=75s --retries=3 \
    CMD curl -f http://localhost:8081/actuator/health || exit 1

# Java 21 preview feature support
ENTRYPOINT ["java", "--enable-preview", "-jar", "app.jar"]
