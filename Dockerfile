# ProcureFlow: the React build and the Spring Boot API in one image (one origin, one HTTPS address).
# No secrets are needed to build it; database settings are given only when the container runs.

# 1. Build the React application from the lockfile.
FROM node:24.24.0-alpine3.25 AS frontend
WORKDIR /build/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/index.html frontend/vite.config.js ./
COPY frontend/public ./public
COPY frontend/src ./src
RUN npm run build

# 2. Package the Spring Boot JAR with the frontend inside it (Maven profile "production").
FROM eclipse-temurin:21.0.13.1_2-jdk-noble AS backend
WORKDIR /build/backend
COPY backend/mvnw backend/pom.xml ./
COPY backend/.mvn ./.mvn
# Dependencies are downloaded before the sources are copied, so this layer is reused until pom.xml changes.
RUN sh mvnw -B -ntp -Pproduction dependency:go-offline
COPY backend/src/main ./src/main
COPY --from=frontend /build/frontend/dist ../frontend/dist
RUN test -f ../frontend/dist/index.html && sh mvnw -B -ntp -Pproduction -Dmaven.test.skip=true package

# 3. Run it on a small Java runtime as an unprivileged user.
FROM eclipse-temurin:21.0.13.1_2-jre-alpine-3.24
RUN addgroup -S procureflow && adduser -S -G procureflow procureflow
WORKDIR /app
COPY --from=backend /build/backend/target/procureflow.jar ./procureflow.jar
USER procureflow

ENV SPRING_PROFILES_ACTIVE=prod
# Sized from the container's memory limit. Override with the same variable on the hosting platform.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
# The application listens on $PORT, or 8080 when it is not set.
EXPOSE 8080

# Exec form: Java is process 1 and receives the stop signal, so it shuts down gracefully.
ENTRYPOINT ["java", "-jar", "/app/procureflow.jar"]
