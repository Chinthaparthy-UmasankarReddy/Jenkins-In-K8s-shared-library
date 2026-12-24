FROM eclipse-temurin:21-jre-alpine AS runtime

RUN apk update && apk upgrade --no-cache \
    && addgroup -S appgroup && adduser -S appuser -G appgroup

WORKDIR /app
COPY --chown=appuser:appgroup target/uma-devsecops-demo-1.0.0-SNAPSHOT.jar app.jar

EXPOSE 8080
USER appuser

ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-jar", "app.jar"]




