# Stage 1: Build JAR and collect runtime dependencies
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

COPY pom.xml .
RUN mvn -q dependency:go-offline

COPY src ./src
RUN mvn -q package -DskipTests && \
    mvn -q dependency:copy-dependencies -DoutputDirectory=target/libs

# Stage 2: Lean runtime image
FROM eclipse-temurin:17-jre-jammy
WORKDIR /app

COPY --from=build /build/target/query-rewrite-anonymizer-1.0.0-SNAPSHOT.jar ./app.jar
COPY --from=build /build/target/libs ./libs

ENV SQLITE_DB_PATH=/data/hospital.db
ENV PORT=8003

EXPOSE 8003

CMD ["java", "-cp", "app.jar:libs/*", "com.anonymizer.api.EthicalGuardServer"]