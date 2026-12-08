# One Dockerfile for every service: docker-compose passes SERVICE as a build arg
FROM eclipse-temurin:21-jdk AS build
ARG SERVICE
WORKDIR /app
COPY . .
RUN chmod +x gradlew && ./gradlew :${SERVICE}:bootJar --no-daemon -q

FROM eclipse-temurin:21-jre
ARG SERVICE
WORKDIR /app
COPY --from=build /app/${SERVICE}/build/libs/*.jar app.jar
ENTRYPOINT ["java", "-jar", "app.jar"]
