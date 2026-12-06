# Nexus connections

DS-003 adds a **Nexus connections** screen at `/nexus-connections`. It stores Nexus User Tokens encrypted and registers repositories by name as RELEASE or SNAPSHOT. The application uses read-only Nexus API requests for checks. Archiving changes the Deployment System catalog.

## Configuration

Create a YAML file outside the repository. Restrict its permissions to the application account and authorized administrators. In Docker, the application runs as UID 10001, which must be able to read the mounted file.

```yaml
active-key-id: "nexus-key-1"
keys:
  nexus-key-1: "<Base64 encoding of 32 random bytes>"
```

Generate each new key with a cryptographically secure source such as `openssl rand -base64 32`. Put the result in the protected file. The application reads the keyring at startup. Existing records use the key ID saved with the ciphertext. Keep historical keys until rotation and verification are complete and the retention needs of backups have been accounted for.

For Hybrid startup, export these settings in the shell that starts the backend.

```bash
export DS_ENCRYPTION_KEYS_FILE=/absolute/path/to/encryption-keys.yaml
export DS_SECURITY_NEXUS_ALLOWED_HOSTS=nexus.example.org
```

For Full Docker, set the same two variables in `.env` and start the overlay.

```bash
docker compose -f compose.yaml -f compose.nexus.yaml up --build -d
```

The overlay mounts the file read-only. Configure internal CAs via the JVM truststore. Host entries are exact and comma-separated. HTTP is available only for explicitly allowed loopback hosts with `DS_SECURITY_NEXUS_ALLOW_LOCAL_HTTP=true` and test credentials.

| Backend property | Default |
|---|---|
| `ds.nexus.connect-timeout` | `5s` |
| `ds.nexus.response-timeout` | `10s` |
| `ds.nexus.attempts` | `3` |
| `ds.nexus.retry-delays` | `1s,2s` |
| `ds.nexus.total-timeout` | `30s` |

The implementation checks that anonymous access to `GET /service/rest/v1/repositories` is refused and that the same request succeeds with the supplied User Token. A repository check additionally requires the repository to be visible and `GET /service/rest/v1/assets?repository=…` to return a valid result, including an empty page. Confirm this contract and the minimal read privileges on the target Nexus 3 edition and version during acceptance. If the endpoint allows anonymous access, DS reports `NEXUS_AUTH_NOT_PROVEN`.

[Sonatype Nexus authentication](https://help.sonatype.com/en/authentication.html) · [Nexus REST API reference](https://help.sonatype.com/en/api-reference.html)

## Manual key rotation

Stop all Deployment System instances that can change credentials. Add the new key to the protected YAML, make it active and keep all old keys. Use the same database configuration as the backend.

```bash
java -jar backend/target/deployment-system-0.1.0-SNAPSHOT.jar keys status
java -jar backend/target/deployment-system-0.1.0-SNAPSHOT.jar keys rotate --dry-run
java -jar backend/target/deployment-system-0.1.0-SNAPSHOT.jar keys rotate
java -jar backend/target/deployment-system-0.1.0-SNAPSHOT.jar keys verify
```

With Full Docker, stop the `backend` service and use `docker compose -f compose.yaml -f compose.nexus.yaml run --rm backend keys rotate`, substituting each command above. Keep PostgreSQL running. The CLI reports counts and exits with a nonzero code on failure. Rotation processes records individually, including archived connections. A second invocation continues from the remaining historical key IDs.

## Verification

Run the backend and browser suites from the repository root with Java 21, Maven, Node, Docker Compose, and Playwright's Chromium installed.

```bash
mvn -f backend/pom.xml -Dtest=NexusApiTest,NexusUrlPolicyTest,EncryptionServiceTest test
npm --prefix frontend ci
npm --prefix frontend run build
npm --prefix frontend test
npm --prefix frontend run test:e2e -- nexus.spec.ts
```

The API tests use PostgreSQL 17.12 and a local Nexus HTTP fixture. To use an existing test PostgreSQL server, set `DS_TEST_POSTGRES_URL`, `DS_TEST_POSTGRES_USER` and `DS_TEST_POSTGRES_PASSWORD`. The test creates and removes an isolated schema. The browser test uses the real UI, backend and PostgreSQL against a local Nexus fixture. To run it against an isolated Hybrid stack, set `DS_NEXUS_E2E_URL` to the frontend URL and start `node frontend/tests/e2e/nexus-fixture.mjs` next to the backend. The backend must allow local HTTP for the fixture.

For manual acceptance on a real Nexus 3 instance, record its edition and version, the technical account's read privileges and the results below. Keep all credentials out of evidence.

1. Save a connection with a valid User Token over HTTPS. Confirm that an unauthenticated request is refused and that a wrong token fails without creating a row.
2. Register accessible RELEASE and SNAPSHOT repositories. Confirm that an absent or inaccessible repository is rejected and that a readable empty repository succeeds.
3. Check the connection and each repository separately. Replace the token, confirm active repository indicators reset, then check those repositories again. Verify that a failed replacement preserves the previous token and diagnostics.
4. Archive a repository, restore it, and confirm the same UUID. Archive a connection after reviewing its repository list and confirm the historical diagnostics under **Show archived**.
5. Confirm the scenarios with a read-only token and, if used by the target installation, a Read/Write token. Record the observed permission and TLS failures with safe diagnostics.
