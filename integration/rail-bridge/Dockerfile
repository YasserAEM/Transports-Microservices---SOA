FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
COPY integration/bridge-idempotency integration/bridge-idempotency
COPY integration/air-bridge/pom.xml integration/air-bridge/pom.xml
COPY integration/canonical-model/pom.xml integration/canonical-model/pom.xml
COPY integration/rail-bridge/pom.xml integration/rail-bridge/pom.xml
COPY integration/canonical-model/src integration/canonical-model/src
COPY integration/rail-bridge/src integration/rail-bridge/src
RUN mvn -B -pl integration/rail-bridge -am -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/integration/rail-bridge/target/rail-bridge-*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
