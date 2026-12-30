# Multi-stage Full-Stack Docker build (Angular Frontend + Spring Boot Backend + Nginx)
# Stage 1: Build Angular Frontend
FROM node:22-alpine AS frontend-build
WORKDIR /frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

# Stage 2: Build Spring Boot Backend
FROM maven:3.9.9-eclipse-temurin-21-alpine AS backend-build
WORKDIR /app
COPY backend/pom.xml .
RUN mvn dependency:go-offline -B || true
COPY backend/src src
RUN mvn clean package -DskipTests

# Stage 3: Lightweight Runtime (JRE 21 + Nginx serving Frontend & proxying /api to Spring Boot)
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

RUN apk add --no-cache nginx \
    && addgroup -S posgroup \
    && adduser -S posuser -G posgroup \
    && mkdir -p /usr/share/nginx/html /tmp/nginx \
    && chown -R posuser:posgroup /app /usr/share/nginx/html /tmp/nginx

COPY --from=frontend-build /frontend/dist/pos-frontend/browser /usr/share/nginx/html
COPY --from=backend-build /app/target/*.jar /app/app.jar
COPY docker/nginx.conf.template /app/nginx.conf.template

RUN tr -d '\r' < /app/nginx.conf.template > /app/nginx.conf.clean \
    && mv /app/nginx.conf.clean /app/nginx.conf.template \
    && printf '%s\n' \
      '#!/bin/sh' \
      'set -e' \
      'LISTEN_PORT="${PORT:-8080}"' \
      'mkdir -p /tmp/nginx/body /tmp/nginx/proxy /tmp/nginx/fastcgi /tmp/nginx/uwsgi /tmp/nginx/scgi' \
      'sed "s/__PORT__/${LISTEN_PORT}/g" /app/nginx.conf.template > /tmp/nginx.conf' \
      'nginx -c /tmp/nginx.conf' \
      'exec java -Xmx280m -XX:+UseSerialGC -Xss512k -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom -jar /app/app.jar --server.port=8081 --server.address=127.0.0.1' \
      > /app/start.sh \
    && chmod +x /app/start.sh \
    && chown posuser:posgroup /app/start.sh /app/nginx.conf.template

USER posuser

ENV PORT=8080
ENV SPRING_PROFILES_ACTIVE=prod
EXPOSE 8080

ENTRYPOINT ["/app/start.sh"]
