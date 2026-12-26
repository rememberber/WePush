# WePush Next self-host templates

- `container/compose.quickstart.yaml`: local standalone SQLite, persistent data, authenticated API, loopback-only HTTP.
- `container/compose.server.yaml`: local HA acceptance topology using versioned Service images.
- `nginx/wepush-next.conf` and `traefik/compose.override.yaml`: existing TLS reverse proxies and long-lived SSE.
- `kubernetes/`: render with `kubectl kustomize kubernetes`; edit the copied config and domains, make real Secrets via your own secret manager, and apply only after review.
- `monitoring/`: private Prometheus scrape and availability alert examples.

Kubernetes prerequisites: an external PostgreSQL instance, S3 bucket with server-side encryption and appropriate private access, API credentials/master key/artifact signing key in `wepush-next-secrets`, TLS ingress Secret `wepush-next-http-tls`, Agent CA Secret `wepush-next-agent-ca` (keys `ca-key.pem` and `ca-certificate.pem`), gRPC TLS Secret `wepush-next-agent-tls` (keys `tls.crt`, `tls.key`, `ca.crt`). The gRPC server certificate must cover the host used by the Agent and client trust must match the CA. `config.example.yaml` contains **placeholder** Secret values, is not included in Kustomize, and is not deployable unchanged.

For a first deployment or migration, set replicas to 1 in the copied Kustomize source, verify Flyway, readiness, and installation health before restoring the intended replica count. Agent enrollment is optional: create Secret `wepush-next-agent-enrollment` with key `token` for the single optional StatefulSet, choose a supported StorageClass and adjust the HTTPS HTTP endpoint and gRPC hostname. Do not scale using a shared enrollment token. Never discard Agent PVCs on routine restart. Configure network policies, TLS, backup/restore and ingress restrictions before exposing this template. Do not expose operational actuator endpoints publicly.

See [deployment-and-operations.md](../../docs/deployment-and-operations.md#7-serverha-容器拓扑) for commands, image versioning, rollback, and caveats.
