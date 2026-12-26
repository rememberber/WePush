# Build context: extracted, checksum-verified WePush Next distribution (not source).
FROM eclipse-temurin:25-jre
ARG VERSION
ARG REVISION
LABEL org.opencontainers.image.source="https://github.com/rememberber/WePush" \
      org.opencontainers.image.title="WePush Next Agent" \
      org.opencontainers.image.version="$VERSION" \
      org.opencontainers.image.revision="$REVISION" \
      org.opencontainers.image.licenses="MIT"
RUN groupadd --system --gid 10002 wepush-agent \
    && useradd --system --uid 10002 --gid 10002 --home /var/lib/wepush-next-agent --shell /usr/sbin/nologin wepush-agent \
    && install -d -m 0700 -o 10002 -g 10002 /var/lib/wepush-next-agent /var/lib/wepush-next-agent/plugins/active /var/lib/wepush-next-agent/tmp
COPY lib/wepush-next-agent.jar /opt/wepush-next/wepush-next-agent.jar
COPY LICENSE.txt /opt/wepush-next/LICENSE.txt
USER 10002:10002
WORKDIR /var/lib/wepush-next-agent
ENV WEPUSH_AGENT_IDENTITY_PATH=/var/lib/wepush-next-agent/identity.json WEPUSH_AGENT_STATE_PATH=/var/lib/wepush-next-agent/journal.json WEPUSH_AGENT_EVENT_OUTBOX_PATH=/var/lib/wepush-next-agent/event-outbox WEPUSH_AGENT_COMPLETION_OUTBOX_PATH=/var/lib/wepush-next-agent/completion-outbox WEPUSH_PLUGIN_ACTIVE_PATH=/var/lib/wepush-next-agent/plugins/active WEPUSH_JAVA_OPTS="-XX:MaxRAMPercentage=75 -Djava.io.tmpdir=/var/lib/wepush-next-agent/tmp"
ENTRYPOINT ["sh", "-c", "exec java $WEPUSH_JAVA_OPTS -jar /opt/wepush-next/wepush-next-agent.jar"]
