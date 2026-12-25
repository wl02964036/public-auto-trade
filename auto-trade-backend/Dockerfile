# ===== 第一階段：用 Maven 編譯打包 =====
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app

# 使用鏡像站，並在下載失敗（例如被限流 429）時自動重試，最多 10 次、每次間隔 10 秒
COPY maven-settings.xml /root/.m2/settings.xml
ENV MAVEN_OPTS="-Daether.transport.http.retryHandler.count=10 -Daether.transport.http.retryHandler.interval=10000"

# 先只複製 pom.xml 下載依賴，原始碼沒變動時可以重用快取
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
# 測試需要資料庫，已在 GitHub Actions CI 跑過，這裡略過
RUN mvn -B -q package -DskipTests

# ===== 第二階段：只放執行需要的 JRE 與 jar，映像檔比較小 =====
# 釘住 Temurin 17.0.21+9：起把 eMudhra 外洩的中繼憑證列入 blocked.certs（CVE-2026-91403，2026-10）。
# 寫死版本 Render 才一定重抓；之後有新的安全更新再改這行
FROM eclipse-temurin:17.0.21_9-jre
WORKDIR /app

# 不用 root 執行，降低被入侵時的風險
RUN useradd --system --uid 1001 appuser
USER appuser

COPY --from=build /app/target/*.jar app.jar

# Render 免費方案只有 512MB 記憶體，限制 JVM 用量避免被系統砍掉
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseSerialGC -XX:TieredStopAtLevel=1"

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
