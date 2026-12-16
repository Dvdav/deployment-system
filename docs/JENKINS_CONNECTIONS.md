# Jenkins connections

Open `/jenkins-connections` to register a Jenkins controller with one or more full job paths. Each path is relative to the controller and uses slash-separated Jenkins item names, for example `Delivery/Release/Deploy`. Deployment System detects Pipeline and Multibranch Pipeline and reads their metadata through Jenkins Remote Access API.

The connection check verifies that an unauthenticated request has no authenticated Jenkins identity, then verifies that the API token authenticates as the supplied username. It also checks the controller's read API. The account needs **Overall/Read** and **Job/Read** for the selected jobs and their folders. A non-anonymous username reported by Jenkins must match the supplied username. Jenkins' authorization strategy may present a hidden job as absent; the job check reports both possibilities. [Jenkins Remote Access API](https://www.jenkins.io/doc/book/using/remote-access-api/) · [Jenkins permissions](https://www.jenkins.io/doc/book/security/access-control/permissions/)

## Configuration

Configure an existing protected [encryption key file](NEXUS_CONNECTIONS.md#configuration) and set the Jenkins allowlist in the backend process.

```bash
export DS_ENCRYPTION_KEYS_FILE=/absolute/path/to/encryption-keys.yaml
export DS_SECURITY_JENKINS_ALLOWED_HOSTS=jenkins.example.org
```

For Full Docker, set the same variables in `.env` and run the existing read-only key mount overlay.

```bash
docker compose -f compose.yaml -f compose.nexus.yaml up --build -d
```

Host names are exact and comma-separated. Use HTTPS and configure internal CAs through the JVM truststore. In a local Hybrid test, an explicitly allowed loopback host can use HTTP with `DS_SECURITY_JENKINS_ALLOW_LOCAL_HTTP=true`. The app uses the same keys CLI for stored Nexus and Jenkins credentials, including archived records. See [key rotation](NEXUS_CONNECTIONS.md#manual-key-rotation).

Timeouts and retries can be configured through `ds.jenkins.connect-timeout` (5 seconds), `ds.jenkins.response-timeout` (10 seconds), `ds.jenkins.total-timeout` (30 seconds), `ds.jenkins.attempts` (3) and `ds.jenkins.retry-delays` (1 and 2 seconds). A check or sync respects the overall deadline and sends GET requests to the configured origin. Redirects are disabled.

## Catalog and synchronization

Saving a new connection checks the supplied API token and every entered path. A Pipeline starts with one immutable parameter revision. A Multibranch Pipeline registers its parent, with branch contracts tracked separately after synchronization of a selected branch. **Sync Parameters** refreshes a Pipeline or the previously synchronized branches of a Multibranch job. An unchanged contract keeps its revision and an unsuccessful sync preserves the last successful snapshot.

A missing Jenkins job gets a diagnostic and keeps its registration. An observed type change gets a separate warning and requires confirmation. Restoring an archived job or accepting a different type retains its UUID and revision history. Reusing an archived connection name or URL creates a new connection. Catalog archiving leaves the Jenkins jobs in place.

## Verification

Run the following from the repository root with Java 21, Maven, Node, Docker Compose and Playwright's Chromium installed.

```bash
mvn -f backend/pom.xml -Dtest=ExternalJobCatalogTest,JenkinsApiTest test
npm --prefix frontend ci
npm --prefix frontend run build
npm --prefix frontend test
npm --prefix frontend run test:e2e -- jenkins.spec.ts
```

To use an existing PostgreSQL test server, set `DS_TEST_POSTGRES_URL`, `DS_TEST_POSTGRES_USER` and `DS_TEST_POSTGRES_PASSWORD`. Each backend test suite creates and removes an isolated schema.

The browser test can also use an isolated Hybrid stack via `DS_JENKINS_E2E_URL`. Its default fixture is `node frontend/tests/e2e/jenkins-fixture.mjs`, started on the backend's loopback interface. For a real isolated controller, configure `DS_JENKINS_E2E_JENKINS`, `DS_JENKINS_E2E_USERNAME`, `DS_JENKINS_E2E_TOKEN` and `DS_JENKINS_E2E_REPLACEMENT` in the test runner. Use short-lived test tokens for an account with read access and prepare a Pipeline named `Deploy` and a Multibranch Pipeline named `Services`. The browser test disables traces, screenshots, and video when supplied a real test token.

For manual acceptance, record the controller and plugin versions, granted read permissions, and behavior below.

1. Save a connection over HTTPS with a valid token and both types of job. Confirm invalid credentials or an inaccessible path leave the catalog unchanged.
2. Run an independent check on the connection and each job. Verify a missing job becomes degraded, stays registered, and recovers when the same path returns.
3. Replace the token. Confirm a failed replacement preserves credentials and diagnostics, and a successful replacement resets active job diagnostics until each is checked again.
4. Sync an ordinary Pipeline before and after a parameter change. Verify the revision changes once. Check an empty contract and a parameter read error separately. Register a Multibranch parent and verify that the catalog does not fetch unsynchronized branch contracts.
5. Review and confirm a type change on the same path. Archive and restore a job and verify its UUID is unchanged. Check the last-job restriction and the cascade preview for a connection.
