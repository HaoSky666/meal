FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /workspace
COPY . .
RUN --mount=type=cache,target=/root/.m2 \
  sed -i 's/\r$//' mvnw && chmod +x mvnw && ./mvnw -q -Dmaven.test.skip=true package
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S meal && adduser -S meal -G meal
USER meal
WORKDIR /app
COPY --from=build /workspace/target/meal-service-1.0.0.jar app.jar
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=30s --retries=12 \
  CMD wget -q -O /dev/null http://127.0.0.1:8080/actuator/health || exit 1
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-jar","app.jar"]
