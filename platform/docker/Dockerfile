# syntax=docker/dockerfile:1.7

# ---- SPA build ---------------------------------------------------------- #
FROM node:22-alpine AS web
WORKDIR /workspace/apps/web
COPY apps/web/package.json apps/web/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY apps/web/ ./
RUN npm run build

# ---- API build ---------------------------------------------------------- #
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml ./
COPY modules ./modules
COPY apps/api ./apps/api
COPY --from=web /workspace/apps/web/dist/ /workspace/apps/api/src/main/resources/static/
RUN mvn -B -DskipTests package

# ---- Runtime ------------------------------------------------------------ #
FROM eclipse-temurin:21-jre-alpine
RUN apk upgrade --no-cache \
    && apk add --no-cache curl \
    && addgroup -S opspilot \
    && adduser -S opspilot -G opspilot
WORKDIR /app
COPY --from=build /workspace/apps/api/target/opspilot-api-0.1.0-SNAPSHOT.jar app.jar
USER opspilot
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=5 \
    CMD curl -fsS http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
