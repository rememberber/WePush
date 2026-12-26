# Build context: extracted, checksum-verified WePush Next distribution (not source).
FROM eclipse-temurin:25-jre
ARG VERSION
ARG REVISION
LABEL org.opencontainers.image.source="https://github.com/rememberber/WePush" \
      org.opencontainers.image.title="WePush Next Service" \
      org.opencontainers.image.version="$VERSION" \
      org.opencontainers.image.revision="$REVISION" \
      org.opencontainers.image.licenses="MIT"
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/* \
    && groupadd --system --gid 10001 wepush \
    && useradd --system --uid 10001 --gid 10001 --home /var/lib/wepush-next --shell /usr/sbin/nologin wepush \
    && install -d -m 0700 -o 10001 -g 10001 /var/lib/wepush-next /var/lib/wepush-next/tmp
COPY lib/wepush-next-service.jar /opt/wepush-next/wepush-next-service.jar
COPY web /opt/wepush-next/web
COPY LICENSE.txt /opt/wepush-next/LICENSE.txt
USER 10001:10001
WORKDIR /var/lib/wepush-next
ENV WEPUSH_BIND_ADDRESS=0.0.0.0 WEPUSH_WEB_ROOT=file:/opt/wepush-next/web/ \
    WEPUSH_DATABASE_PATH=/var/lib/wepush-next/data/wepush-next.db \
    WEPUSH_MASTER_KEY_PATH=/var/lib/wepush-next/secrets/master-key.json \
    WEPUSH_ARTIFACT_ROOT=/var/lib/wepush-next/artifacts \
    WEPUSH_AGENT_CA_KEY_PATH=/var/lib/wepush-next/agent-ca/ca-key.pem \
    WEPUSH_AGENT_CA_CERTIFICATE_PATH=/var/lib/wepush-next/agent-ca/ca-certificate.pem \
    WEPUSH_JAVA_OPTS="-XX:MaxRAMPercentage=75 -Djava.io.tmpdir=/var/lib/wepush-next/tmp"
EXPOSE 18990 19090
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=12 CMD curl --fail --silent http://127.0.0.1:18990/actuator/health/readiness >/dev/null || exit 1
ENTRYPOINT ["sh", "-c", "exec java $WEPUSH_JAVA_OPTS -jar /opt/wepush-next/wepush-next-service.jar"]
