# Build context is the repo root (see docker-compose.yml)
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY gradlew settings.gradle ./
COPY gradle gradle
COPY scheduling-service scheduling-service
RUN chmod +x gradlew && ./gradlew :scheduling-service:bootJar --no-daemon -q

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/scheduling-service/build/libs/*.jar app.jar
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "app.jar"]
