# syntax=docker/dockerfile:1

# ---- Build stage --------------------------------------------------------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace

# Cache dependencies first (pom rarely changes vs. sources).
COPY pom.xml .
RUN mvn -q -B dependency:go-offline

COPY src ./src
RUN mvn -q -B -DskipTests package

# ---- Runtime stage ------------------------------------------------------
FROM eclipse-temurin:21-jre AS runtime
WORKDIR /app

# Copy the fat jar produced by spring-boot-maven-plugin.
COPY --from=build /workspace/target/*.jar app.jar

EXPOSE 8080

# Health probe against the actuator endpoint.
HEALTHCHECK --interval=30s --timeout=3s --start-period=40s --retries=3 \
  CMD wget -qO- http://localhost:8080/actuator/health | grep -q '"status":"UP"' || exit 1

ENTRYPOINT ["java", "-jar", "app.jar"]
