FROM eclipse-temurin:21-jre-alpine AS runtime

RUN apk update && apk upgrade --no-cache \
    && addgroup -g 10001 -S appgroup \
    && adduser -u 10001 -S appuser -G appgroup

WORKDIR /app
COPY --chown=10001:10001 target/uma-devsecops-demo-1.0.0-SNAPSHOT.jar app.jar

EXPOSE 8080
USER 10001:10001

ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-jar", "app.jar"]

