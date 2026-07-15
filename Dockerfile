FROM eclipse-temurin:17-jdk-jammy AS build

WORKDIR /build
COPY src/main/java/vn/pricecompare/App.java src/main/java/vn/pricecompare/App.java
RUN mkdir -p out \
    && javac -encoding UTF-8 -d out src/main/java/vn/pricecompare/App.java

FROM eclipse-temurin:17-jre-jammy

RUN groupadd --system app \
    && useradd --system --gid app --home-dir /app --shell /usr/sbin/nologin app

WORKDIR /app
COPY --from=build --chown=app:app /build/out ./out
COPY --chown=app:app public ./public
RUN mkdir -p /app/data /app/secrets \
    && chown app:app /app/data /app/secrets \
    && chmod 700 /app/data /app/secrets

USER app
ENV PORT=8080
EXPOSE 8080

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-cp", "out", "vn.pricecompare.App"]
