FROM eclipse-temurin:17.0.15_6-jdk AS build
WORKDIR /src
COPY gradlew build.gradle.kts settings.gradle.kts gradle.properties ./
COPY gradle ./gradle
RUN --mount=type=cache,id=clarity-gradle,target=/root/.gradle,sharing=locked ./gradlew --version
COPY api-client ./api-client
COPY openapi ./openapi
COPY backend ./backend
RUN --mount=type=cache,id=clarity-gradle,target=/root/.gradle,sharing=locked ./gradlew --no-daemon --max-workers=2 -PbackendOnly=true :backend:installDist

FROM eclipse-temurin:17.0.15_6-jre
WORKDIR /app
COPY --from=build /src/backend/build/install/backend /app
USER 10001
EXPOSE 8080
ENTRYPOINT ["/app/bin/backend"]
