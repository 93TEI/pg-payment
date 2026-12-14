FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
COPY build/libs/llm-service-*.jar app.jar
EXPOSE 8082
ENTRYPOINT ["java", "-jar", "app.jar"]
