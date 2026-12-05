FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
COPY integration/bridge-idempotency integration/bridge-idempotency
COPY integration/air-bridge/pom.xml integration/air-bridge/pom.xml
COPY integration/rail-bridge/pom.xml integration/rail-bridge/pom.xml
COPY integration/canonical-model/pom.xml integration/canonical-model/pom.xml
COPY integration/events/pom.xml integration/events/pom.xml
COPY integration/canonical-model/src integration/canonical-model/src
COPY integration/events/src integration/events/src
COPY services/carsharing-service/pom.xml services/carsharing-service/pom.xml
COPY services/pricing-service/pom.xml services/pricing-service/pom.xml
COPY services/booking-service/pom.xml services/booking-service/pom.xml
COPY services/notification-service/pom.xml services/notification-service/pom.xml
COPY gateway/pom.xml gateway/pom.xml
COPY orchestrator/pom.xml orchestrator/pom.xml
COPY services/notification-service/src services/notification-service/src
RUN --mount=type=cache,id=mobilite-maven,target=/root/.m2/repository,sharing=locked mvn -B -pl services/notification-service -am -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
ARG OTEL_AGENT_VERSION=2.22.0
ADD --checksum=sha256:53b34ae7a9ac9497ac16607fc6c74f10bb3cf818dc241789a067c47b0bdc2ea0 https://repo.maven.apache.org/maven2/io/opentelemetry/javaagent/opentelemetry-javaagent/${OTEL_AGENT_VERSION}/opentelemetry-javaagent-${OTEL_AGENT_VERSION}.jar /app/opentelemetry-javaagent.jar
COPY --from=build /build/services/notification-service/target/notification-service-*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-javaagent:/app/opentelemetry-javaagent.jar", "-jar", "/app/app.jar"]
