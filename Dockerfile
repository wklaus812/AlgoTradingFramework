FROM maven:3-eclipse-temurin-21 AS jar-build
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -DskipTests package

FROM eclipse-temurin:21-jre AS final
WORKDIR /app
COPY --from=jar-build /app/target/trading-bot.jar /app/trading-bot.jar

RUN groupadd --system bot \
 && useradd --system --gid bot --no-create-home bot \
 && mkdir -p /data \
 && chown bot:bot /data

ENV DB_PATH=/data/TradeHistory
USER bot
ENTRYPOINT ["java", "-jar", "/app/trading-bot.jar"]