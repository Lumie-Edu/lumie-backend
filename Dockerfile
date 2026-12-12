# syntax=docker/dockerfile:1.7
# Build stage
FROM eclipse-temurin:21-jdk AS builder

WORKDIR /workspace

# Copy gradle files
COPY gradlew .
COPY gradle gradle
COPY build.gradle.kts .
COPY settings.gradle.kts .
COPY gradle.properties .
COPY config config

# Copy all modules
COPY libs libs
COPY modules modules
COPY app app

# Local builder cache mounts accelerate repeated builds on a persistent builder.
RUN --mount=type=cache,target=/root/.gradle,id=gradle-home \
    --mount=type=cache,target=/workspace/.gradle,id=gradle-project \
    chmod +x gradlew && \
    ./gradlew :app:bootJar -x test --no-daemon

FROM eclipse-temurin:21-jre-alpine AS extract
WORKDIR /workspace
COPY --from=builder /workspace/app/build/libs/lumie-backend.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --destination extracted

# Runtime stage
FROM eclipse-temurin:21-jre-alpine

RUN addgroup -g 1000 spring && \
    adduser -u 1000 -G spring -D spring

WORKDIR /app

COPY --from=extract --chown=spring:spring /workspace/extracted/dependencies/ ./
COPY --from=extract --chown=spring:spring /workspace/extracted/spring-boot-loader/ ./
COPY --from=extract --chown=spring:spring /workspace/extracted/snapshot-dependencies/ ./
COPY --from=extract --chown=spring:spring /workspace/extracted/application/ ./

USER spring:spring

EXPOSE 8080

ENV TZ=UTC
ENV JAVA_OPTS="-XX:+UseG1GC -XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom -Duser.timezone=UTC"

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
