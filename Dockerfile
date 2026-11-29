FROM eclipse-temurin:17.0.15_6-jdk AS build
WORKDIR /src
COPY gradlew build.gradle.kts settings.gradle.kts gradle.properties ./
COPY gradle ./gradle
COPY api-client ./api-client
COPY openapi ./openapi
COPY backend ./backend
RUN ./gradlew --no-daemon -PbackendOnly=true :backend:installDist

FROM eclipse-temurin:17.0.15_6-jre
WORKDIR /app
COPY --from=build /src/backend/build/install/backend /app
USER 10001
EXPOSE 8080
ENTRYPOINT ["/app/bin/backend"]
