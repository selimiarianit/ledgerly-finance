FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml ./pom.xml
COPY core/pom.xml ./core/pom.xml
COPY identity/pom.xml ./identity/pom.xml
COPY banking/pom.xml ./banking/pom.xml
COPY documents/pom.xml ./documents/pom.xml
COPY reporting/pom.xml ./reporting/pom.xml
COPY audit/pom.xml ./audit/pom.xml
COPY application/pom.xml ./application/pom.xml
COPY core/src ./core/src
COPY identity/src ./identity/src
COPY banking/src ./banking/src
COPY documents/src ./documents/src
COPY reporting/src ./reporting/src
COPY audit/src ./audit/src
COPY application/src ./application/src
RUN mvn -B -pl application -am package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 appuser
COPY --from=build /workspace/application/target/application-0.1.0-SNAPSHOT.jar /app/app.jar
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
