# Tek imaj: arayüz derlemesi Spring Boot tarafından sunulur. Klasör düzeni depodakiyle aynıdır, böylece
# application.yml içindeki göreli yollar (./data, ../datasets, ../frontend/dist) değişmeden çalışır.
FROM node:22-alpine AS frontend
WORKDIR /src/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS backend
WORKDIR /src/backend
COPY backend/pom.xml ./
RUN mvn -B -q dependency:go-offline
COPY contracts/ /src/contracts/
COPY backend/src ./src
RUN mvn -B -q package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app/backend
COPY --from=backend /src/backend/target/threat-modeling-backend-*.jar app.jar
COPY --from=frontend /src/frontend/dist /app/frontend/dist
COPY datasets/ /app/datasets/
# Kalıcı veri (SQLite, yüklemeler, bilgi tabanı) /app/backend/data altındadır; buraya volume bağlanmalıdır.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70"
EXPOSE 8080
CMD ["java", "-jar", "app.jar"]
