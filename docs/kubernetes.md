# Installing Canarealm on Kubernetes with Helm

The Helm chart runs Canarealm as one pod with a Service, an optional Ingress, and a PersistentVolumeClaim
for the H2 database. It uses the same image as the Compose install, `ghcr.io/iamtechavi/canarealm`.
Read [install.md](install.md) first for what Canarealm needs in Keycloak; this page only covers the
Kubernetes side.

The chart is published as an OCI artifact, `oci://ghcr.io/iamtechavi/charts/canarealm`, with the same version
as the image. Its source is in `deploy/helm/canarealm/`. A published chart pins the image by the signed
digest of its release (`image.digest`).

> **Before the first release.** Until the chart and the image are published, install the chart from a
> clone of the community repository (`helm install canarealm deploy/helm/canarealm ...` instead of the
> `oci://` address) and push the image, with the free features only, to a registry of your own from the
> clone: `docker login registry.example.com`,
> then `./gradlew -Pversion=0.1.0 -Pcanarealm.image=registry.example.com/canarealm/canarealm :canarealm-app:jib`
> (both platforms, JDK 25 needed; the clone must be a git checkout without local changes). Then set
> `image.repository=registry.example.com/canarealm/canarealm`.

## Before you start

- Kubernetes 1.29 or newer, and Helm 3 or 4. The chart was checked with Helm 3.14 and 4.3, and its output
  against the schemas of Kubernetes 1.29, 1.35, 1.36 and 1.37.
- A namespace, here `canarealm`.
- A StorageClass that gives a `ReadWriteOnce` volume for the H2 file, or a PostgreSQL database.
- The Keycloak client `canarealm-reader` with its secret, as in
  [step 1 of install.md](install.md#step-1-create-the-reader-client-in-keycloak). The Pro token canary
  needs a second client, `canarealm-canary` (see [canary.md](canary.md#setting-up-the-canary-client-in-keycloak)).
- The pod must reach Keycloak at `keycloak.url`, and your SMTP server for e-mail alerts.

## Create the Secret

The chart does not create a Secret. It reads the secrets from one Secret that you create, so they never
appear in your values file or in Helm's release history. The key names are fixed:

| Key | Needed | Becomes |
|---|---|---|
| `reader-client-secret` | yes | `CANAREALM_KEYCLOAK_READER_CLIENTSECRET` |
| `canary-client-secret` | for the Pro token canary; with a license and the canary on, the pod does not start without it | `CANAREALM_KEYCLOAK_CANARY_CLIENTSECRET` |
| `admin-password` | yes | `CANAREALM_UI_ADMIN_PASSWORD`, a `{bcrypt}` value. The pod does not start without it, so that no generated password ends up in the cluster's logs |
| `mail-password` | when `mail.enabled` and your SMTP server needs a login | `SPRING_MAIL_PASSWORD` |
| `database-password` | when `database.type` is `postgresql` | `SPRING_DATASOURCE_PASSWORD` |
| `oidc-client-secret`, `telegram-bot-token`, `slack-webhook-url`, `teams-webhook-url`, `pagerduty-routing-key` | optional, for Pro features | `CANAREALM_UI_OIDC_CLIENTSECRET`, `CANAREALM_ALERTS_TELEGRAM_BOTTOKEN`, `CANAREALM_ALERTS_SLACK_WEBHOOKURL`, `CANAREALM_ALERTS_TEAMS_WEBHOOKURL`, `CANAREALM_ALERTS_PAGERDUTY_ROUTINGKEY` |
| `metrics-token` | optional, when Prometheus metrics are on ([metrics.md](metrics.md)) | `CANAREALM_METRICS_TOKEN` |
| `license-key` | optional, the Canarealm Pro license key ([license.md](license.md)) | `CANAREALM_LICENSE_KEY` |

This asks for the values without showing them, makes the bcrypt hash of the administrator password (as in
[step 4 of install.md](install.md#step-4-set-the-administrator-password)) and creates the Secret. The values
go through files in a private temporary folder, so they never appear on a command line:

```bash
kubectl create namespace canarealm
secrets=$(mktemp -d)
printf 'Reader client secret: '; read -rs value; echo; printf '%s' "$value" > "$secrets/reader-client-secret"
printf 'New Canarealm admin password: '; read -rs value; echo
hash=$(printf '%s' "$value" | docker run --rm -i httpd:2.4.72-alpine@sha256:5f1037c652aeef1cba075073b478cccb3427c3926acf939f838f3eba33425b34 htpasswd -niBC 12 admin | cut -d: -f2)
printf '{bcrypt}%s' "$hash" > "$secrets/admin-password"
kubectl -n canarealm create secret generic canarealm --from-file="$secrets"
rm -rf "$secrets"; unset value hash
```

Add the optional keys the same way, as more files in that folder (`mail-password`, `database-password`,
`canary-client-secret`, `license-key`). The chart passes an optional key only when the Secret has it.

Canarealm reads the Secret only when the pod starts. After a change of the Secret, restart it:
`kubectl -n canarealm rollout restart deploy/canarealm`.

## Install

A minimal `values.yaml`:

```yaml
keycloak:
  url: https://sso.example.com
  realm: my-realm
secrets:
  existingSecret: canarealm
```

```bash
version=$(curl -fsSL https://api.github.com/repos/iamtechavi/canarealm-community/releases/latest | jq -r '.tag_name | ltrimstr("v")')
helm install canarealm oci://ghcr.io/iamtechavi/charts/canarealm --version "$version" -n canarealm -f values.yaml
kubectl -n canarealm rollout status deploy/canarealm
kubectl -n canarealm logs deploy/canarealm | grep -E 'configured for realm|Check [0-9]+ of realm'
```

The chart refuses values without `keycloak.url`, `keycloak.realm` or `secrets.existingSecret`, and a
`keycloak.url` that is a realm URL. The notes that Helm prints after the install show how to reach the web
interface. Without an Ingress:

```bash
kubectl -n canarealm port-forward svc/canarealm 8190:8190
```

Then open http://localhost:8190 and sign in as `admin`. After the first check (about 10 seconds after the
start) the dashboard says **All clear. The first snapshot is saved.**

`keycloak.url` follows the same rules as in [install.md](install.md#step-3-fill-in-canarealmenv): the base
URL of Keycloak as the pod reaches it, with `/auth` if your Keycloak has it, the same host name Keycloak
uses for itself, and no `_` in the host name. A Keycloak in the same cluster can be reached by its
Service name, for example `http://keycloak.keycloak.svc:8080`. If the checks then fail with HTTP 401, use
the address Keycloak uses for itself instead (see [Troubleshooting](install.md#troubleshooting)).

## What the chart sets up

| Part | Details |
|---|---|
| Deployment | Exactly one replica (there is no `replicaCount` value) with the `Recreate` strategy, so two Canarealm pods never run at the same time. Sessions and the sign-in lockout are kept in memory, and the H2 file can only be opened by one process |
| Pod | Runs as user and group `65532`, `runAsNonRoot`, `fsGroup` `65532`, seccomp `RuntimeDefault`, no service account token, no service links |
| Container | `readOnlyRootFilesystem`, `allowPrivilegeEscalation: false`, all capabilities dropped. `/data` is the volume, `/tmp` a 64 Mi memory volume |
| Probes | `startupProbe` and `livenessProbe` on `/actuator/health/liveness`, `readinessProbe` on `/actuator/health/readiness`, port `http` (8190). They stay up while Keycloak or the database is down, so an outage elsewhere never restarts Canarealm |
| Resources | Requests `cpu: 100m`, `memory: 512Mi`; limit `memory: 768Mi`. The image gives Java half of the limit as heap (see [install.md](install.md#memory)) |
| Service | `ClusterIP` on port 8190 |
| PersistentVolumeClaim | 1 Gi, `ReadWriteOnce`, only for H2. It has `helm.sh/resource-policy: keep`, so `helm uninstall` keeps it |
| Ingress | Optional, path `/` for each host |
| NetworkPolicy | Optional: only the peers in `networkPolicy.ingress.from` may reach port 8190, and with `networkPolicy.egress.enabled` the pod may reach only DNS and the targets in `networkPolicy.egress.rules` |

## Values

| Value | Default | What it is |
|---|---|---|
| `image.repository` | `ghcr.io/iamtechavi/canarealm` | The image without tag |
| `image.tag` | the chart's `appVersion` | The image tag |
| `image.digest` | the signed digest of the release in a published chart, empty in the repository | `sha256:...`; when set, it is used instead of the tag. To use another tag, set it to `""` |
| `image.pullPolicy` | `IfNotPresent` | |
| `imagePullSecrets` | `[]` | For a private registry |
| `keycloak.url` | required | Keycloak's base URL as seen from the pod |
| `keycloak.realm` | required | The watched realm |
| `keycloak.checkInterval` | `PT5M` | Time between two checks, `PT5M` or `5m`; at least 10 seconds |
| `keycloak.readerClientId`, `keycloak.canaryClientId` | `canarealm-reader`, `canarealm-canary` | The Client IDs |
| `keycloak.realms` | `[]` | More realms to watch (Canarealm Pro), see [realms.md](realms.md) |
| `keycloak.allRealms`, `keycloak.excludeRealms` | `false`, `[master]` | Watch every realm the reader can list, except these (Canarealm Pro) |
| `keycloak.readerRealm` | empty | The realm of the reader client; `master` for one reader of several realms |
| `secrets.existingSecret` | required | The name of the Secret above |
| `admin.username` | `admin` | The user name for the web interface |
| `publicUrl` | empty | The address users type, for example `https://canarealm.example.com` |
| `mail.enabled` | `false` | E-mail alerts. Then `mail.from`, `mail.to` (a list) and `mail.host` are required |
| `mail.port`, `mail.username` | `587`, empty | The SMTP port and login; the password is the Secret key `mail-password` |
| `mail.starttls`, `mail.ssl` | `true`, `false` | STARTTLS (port 587), or implicit TLS (port 465: `starttls: false`, `ssl: true`) |
| `database.type` | `h2` | `h2` (a file on the volume) or `postgresql` |
| `database.url`, `database.username` | empty, `canarealm` | For PostgreSQL: `jdbc:postgresql://host:5432/canarealm`, optionally with options such as `?sslmode=verify-full`; never with the password in it |
| `forwardedHeaders.enabled` | `false` | Read the `X-Forwarded-*` headers of a proxy. Always on when `ingress.enabled` is on |
| `forwardedHeaders.trustedProxies` | empty | A regular expression of the proxy addresses to trust, for example `10\.0\.4\.17` |
| `persistence.enabled` | `true` | Off: the H2 file is in an `emptyDir` and is lost with the pod |
| `persistence.existingClaim` | empty | Use this PVC instead of creating one |
| `persistence.storageClass`, `persistence.accessModes`, `persistence.size`, `persistence.annotations` | empty, `[ReadWriteOnce]`, `1Gi`, `{}` | The PVC |
| `service.type`, `service.port`, `service.annotations` | `ClusterIP`, `8190`, `{}` | The Service |
| `ingress.enabled`, `ingress.className`, `ingress.annotations` | `false`, empty, `{}` | The Ingress |
| `ingress.hosts` | `[]` | Host names, at least one when the Ingress is on |
| `ingress.tls` | `[]` | `secretName` and `hosts` for each certificate |
| `networkPolicy.enabled` | `false` | Create a NetworkPolicy for the pod. Then `networkPolicy.ingress.from` needs at least one peer |
| `networkPolicy.ingress.from` | `[]` | NetworkPolicy peers that may reach port 8190, usually the namespace and pods of the ingress controller |
| `networkPolicy.egress.enabled`, `networkPolicy.egress.rules` | `false`, `[]` | Also limit outgoing traffic: DNS is always allowed, everything else needs a rule (Keycloak, SMTP, PostgreSQL) |
| `extraEnv`, `extraEnvFrom` | `[]` | More environment variables for the container |
| `serviceAccount.create`, `serviceAccount.name`, `serviceAccount.annotations` | `true`, empty, `{}` | The service account (its token is never mounted) |
| `podAnnotations`, `podLabels` | `{}` | |
| `podSecurityContext`, `securityContext` | see above | The pod and container security settings |
| `resources` | see above | |
| `tmpSizeLimit` | `64Mi` | The size of `/tmp` |
| `startupProbe`, `livenessProbe`, `readinessProbe` | see above | |
| `terminationGracePeriodSeconds` | `30` | |
| `nodeSelector`, `tolerations`, `affinity` | empty | |

The chart has a `values.schema.json`, so Helm refuses unknown keys and wrong values before anything is
installed.

## An Ingress with TLS, e-mail and PostgreSQL

```yaml
keycloak:
  url: https://sso.example.com
  realm: my-realm
secrets:
  existingSecret: canarealm
publicUrl: https://canarealm.example.com
ingress:
  enabled: true
  className: nginx
  hosts:
    - canarealm.example.com
  tls:
    - secretName: canarealm-tls
      hosts:
        - canarealm.example.com
mail:
  enabled: true
  from: canarealm@example.com
  to:
    - secops@example.com
  host: smtp.example.com
  username: canarealm
database:
  type: postgresql
  url: jdbc:postgresql://postgres.databases.svc:5432/canarealm
  username: canarealm
```

- With the Ingress on, Canarealm reads the forwarded headers, so it sees the browser's address for the
  lockout and marks its cookie `Secure`. By default it trusts these headers from every private address,
  which includes every pod of the cluster. Set `forwardedHeaders.trustedProxies` to the addresses of
  your ingress controller, or let only the ingress controller reach the pod with the chart's
  NetworkPolicy (below). The notes that Helm prints warn when neither is set. Why this matters is in
  [web-ui.md](web-ui.md#behind-a-reverse-proxy).
- With PostgreSQL, no PVC is created, and the Secret needs `database-password`. The database must exist,
  and the user must be allowed to create tables.
- `mail.to` is a list; the chart joins it with commas.
- `deploy/helm/canarealm/ci/` holds two more value files that are checked on every build.

The NetworkPolicy for an ingress-nginx controller in the namespace `ingress-nginx`, with outgoing traffic
limited to Keycloak, the SMTP server and the database:

```yaml
networkPolicy:
  enabled: true
  ingress:
    from:
      - namespaceSelector:
          matchLabels:
            kubernetes.io/metadata.name: ingress-nginx
        podSelector:
          matchLabels:
            app.kubernetes.io/name: ingress-nginx
  egress:
    enabled: true
    rules:
      - to:
          - ipBlock:
              cidr: 203.0.113.10/32
        ports:
          - port: 443
            protocol: TCP
          - port: 587
            protocol: TCP
      - to:
          - namespaceSelector:
              matchLabels:
                kubernetes.io/metadata.name: databases
        ports:
          - port: 5432
            protocol: TCP
```

A NetworkPolicy only works when the cluster's network plugin enforces it. Probes and `kubectl
port-forward` come from the node and keep working.

## Pro features

The token canary, Telegram, Slack, Microsoft Teams and PagerDuty alerts, Keycloak sign-in, the Pro risk rules and Undo need a
Canarealm Pro license. The key goes into the Secret as `license-key` (see [license.md](license.md));
without it these features stay off. Their settings go into
`extraEnv` (see [configuration.md](configuration.md)), their secrets into the optional Secret keys above.
With a license, the token canary is on by default and needs the key `canary-client-secret`; without it the
pod stops at startup and names the setting. To use the other Pro features without the canary, add
`CANAREALM_CANARY_ENABLED` with the value `false` to `extraEnv`.

The chart passes the key as an environment variable, so a new key in the Secret needs a pod restart
(`kubectl -n canarealm rollout restart deploy/canarealm`, as above). With a monthly plan you can avoid that each
month: turn on the license refresh (`CANAREALM_LICENSE_REFRESH_ENABLED` and `CANAREALM_LICENSE_REFRESH_URL` in
`extraEnv`), and Canarealm fetches the renewed key by itself.

## Upgrades

1. Back up the data (see below).
2. Check the signature of the new image and chart (see [security.md](security.md#checking-a-release)).
3. `helm upgrade canarealm oci://ghcr.io/iamtechavi/charts/canarealm --version <new version> -n canarealm -f values.yaml`.
   Since `admin-password` is required, add it to the Secret first if it is missing.

The `Recreate` strategy stops the old pod before the new one starts, so the web interface is away for
the length of a start, a few seconds. Canarealm updates its database tables by
itself at startup. Going back to an older version is not supported: restore the backup instead.

## Backup

- **PostgreSQL:** back it up like your other databases.
- **H2:** take a VolumeSnapshot of the PVC, if your storage supports it. For a copy that is certainly
  consistent, stop Canarealm, copy the file `canarealm.mv.db` from the volume with a helper pod, and
  start Canarealm again. A `helm upgrade` sets the replicas back to one as well.

These commands do that for the release `canarealm` in the namespace `canarealm`. The helper pod runs as
the same user as Canarealm, with the same restrictions:

```bash
kubectl -n canarealm scale deploy/canarealm --replicas=0
while kubectl -n canarealm get pods -l app.kubernetes.io/instance=canarealm,app.kubernetes.io/name=canarealm -o name | grep -q .; do
  sleep 2
done
kubectl -n canarealm apply -f - <<'EOF'
apiVersion: v1
kind: Pod
metadata:
  name: canarealm-backup
spec:
  restartPolicy: Never
  automountServiceAccountToken: false
  securityContext:
    runAsNonRoot: true
    runAsUser: 65532
    runAsGroup: 65532
    fsGroup: 65532
    seccompProfile:
      type: RuntimeDefault
  containers:
    - name: backup
      image: busybox:1.37.0@sha256:5b0da975d434fb4475a57a353c505122dffbe8b066b7414a3a4391e20bc41028
      command: ["sleep", "3600"]
      securityContext:
        allowPrivilegeEscalation: false
        readOnlyRootFilesystem: true
        capabilities:
          drop: ["ALL"]
      volumeMounts:
        - name: data
          mountPath: /data
  volumes:
    - name: data
      persistentVolumeClaim:
        claimName: canarealm
EOF
kubectl -n canarealm wait --for=condition=Ready pod/canarealm-backup --timeout=120s
kubectl -n canarealm cp canarealm-backup:/data/canarealm.mv.db "canarealm-$(date +%F).mv.db"
chmod 600 canarealm-*.mv.db
kubectl -n canarealm delete pod canarealm-backup
kubectl -n canarealm scale deploy/canarealm --replicas=1
```

To restore, run the same commands, but copy the file the other way:
`kubectl -n canarealm cp canarealm-2026-12-22.mv.db canarealm-backup:/data/canarealm.mv.db`. These are
standard `kubectl` steps; Canarealm's tests do not run them against a cluster.

A backup holds the history of the realm settings (with secrets masked), the problems and alerts, and the
user ids and IP addresses of the Keycloak admins who made changes. Keep it as safe as the cluster.

## Uninstall

```bash
helm uninstall canarealm -n canarealm
kubectl -n canarealm delete pvc canarealm
kubectl -n canarealm delete secret canarealm
```

`helm uninstall` keeps the PVC on purpose; the second command deletes the data. Delete the client
`canarealm-reader` in Keycloak too, and `canarealm-canary` if you created it for the token canary.

## Limits

- One replica, no autoscaling. Do not scale the Deployment above one.
- OpenShift is not tested. Its restricted security context assigns its own user id, so set
  `podSecurityContext.runAsUser`, `podSecurityContext.runAsGroup` and `podSecurityContext.fsGroup` to
  `null` there.

## Checking the chart without a cluster

```bash
helm lint deploy/helm/canarealm --strict -f deploy/helm/canarealm/ci/h2-values.yaml
helm template canarealm deploy/helm/canarealm -f values.yaml
```
