FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /workspace

COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
COPY config config
COPY src src

RUN chmod +x gradlew \
    && ./gradlew bootJar --no-daemon \
    && cp $(ls build/libs/*.jar | grep -v -- '-plain\.jar$') /workspace/app.jar

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

RUN addgroup -S orchi && adduser -S -G orchi orchi
COPY --from=build /workspace/app.jar app.jar

USER orchi
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
