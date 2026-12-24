# Threat model

This page lists what the design of OrderHub defends against, the control that does it and the automated test that
fails when the control is removed. It is a working document: a threat without a control, or a control without a test
that exists, is a defect of this page. A test (`SecurityDocumentsTest`) checks that every test named here exists.

It does not state that OrderHub is certified, approved or accredited by anyone. Where it speaks of the cryptographic
profile, the product is *aligned with CNSA 2.0* for the parts it controls: the key exchange, the cipher suite and,
when the issuer signs with `ML-DSA-87`, the signature of tokens. Two parts are not aligned yet: `RS256` tokens stay
accepted for an issuer that still signs with it, and certificates use ECDSA on P-384, because the Java platform does not
authenticate TLS with ML-DSA (see [ADR-0029](../adr/ADR-0029-token-algorithms-key-retrieval-and-transport-profile.md)).

## Scope and assets

In scope: the HTTP API, the bearer-token verification, the one-time credentials, the database connection and its two
accounts, the migration step and the container image. Assets, in order of value: tenant business data and its audit
evidence; the credentials of the database accounts; the one-time credentials of staff and customers; the signing keys
of the identity provider (held by the provider, never by OrderHub); the TLS key of the listener.

Out of scope, and the responsibility of the environment: the identity provider, certificate issuance, network policy
and ingress, the managed database service and its backups, and the delivery channel of the one-time credentials. See
[the deployment section of the security overview](README.md#deployment-responsibility-and-verification).

## Trust boundaries

```mermaid
flowchart LR
    client["Client tier<br/>(browser through a BFF, integrations)"]
    issuer["Identity provider<br/>(signs tokens, publishes keys)"]
    operator["Operator"]

    subgraph deployment["Deployment"]
        listener["HTTP listener"]
        services["Services that own the data<br/>(account orderhub_app)"]
        job["Migration Job<br/>(account orderhub_owner)"]
        ceremony["First-operator command"]
        database[("PostgreSQL")]
    end

    client -- "1. HTTPS, bearer token" --> listener
    listener -- "2. permission and tenant" --> services
    listener -- "3. public keys" --> issuer
    services -- "4. verified TLS, least privilege" --> database
    job -- "4. verified TLS, schema owner" --> database
    ceremony -- "4. verified TLS" --> database
    client -- "5. one-time credential" --> services
    operator -- "5. receipt, once" --> ceremony
    client -. "sign-in, outside OrderHub" .-> issuer
```

The numbers are the sections below.

## Threats, controls and tests

Each test is written as `path#method`. The last column says what the control does not solve.

### 1. Client to the HTTP listener

Anyone who reaches the network of the deployment, authenticated or not.

| # | Threat | Control | Test | What remains |
| --- | --- | --- | --- | --- |
| T18 | A connection is downgraded to TLS 1.2, to AES-128, to a classical key exchange or to a weaker certificate | TLS 1.3, one cipher suite, ML-KEM-1024 groups and ECDSA P-384 signatures, checked at startup on what is in effect | `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedHttpsTransportTest.java#refusesATls12Client`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedHttpsTransportTest.java#refusesAClientThatOffersOnlyAes128`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedHttpsTransportTest.java#refusesAClientThatOffersOnlyX25519`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedHttpsFailClosedTest.java#refusesAListenerCertificateWhoseKeyIsNotP384`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/DatabaseTransportProfileTest.java#aCertificateWithAnRsaKeyIsRefused`; `src/test/java/io/github/piresrenan/orderhub/security/adapter/in/authentication/jwt/KeyFetchGroupsTest.java#anEndpointWithACertificateOutsideTheProfileIsNotRead` | Certificates are still ECDSA on P-384 (see [Known limits](#known-limits)); recorded traffic stays protected. |
| T21 | A server certificate is accepted for the wrong name or authority on the listener | Normal PKIX and host name validation by clients | `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedHttpsTransportTest.java#rejectsClientTrustingDifferentCa`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedHttpsTransportTest.java#rejectsHostnameAbsentFromCertificateSan` | A client that switches its own verification off is outside the control of the server. |
| T10 | A body of unbounded size exhausts memory | No component reads a body before the token is checked; then the bytes are counted while they are read, and the buffer grows with what arrives | `src/test/java/io/github/piresrenan/orderhub/development/NegativeAuthorizationMatrixE2ETest.java#withoutATokenTheServerNeverWaitsForABody`; `src/test/java/io/github/piresrenan/orderhub/api/RequestBodyLimitFilterTest.java#anEndlessBodyIsCutOneByteAfterTheLimit`; `src/test/java/io/github/piresrenan/orderhub/api/RequestBodyLimitFilterTest.java#theBufferStartsSmallWhateverLengthTheCallerDeclares` | Many authenticated callers can still send bodies at the limit at the same time: a rate limit belongs at the edge. |
| T23 | The API documentation page is open to anyone in a deployment | Anonymous documentation exists only under `dev` and never with `retained`, `production`, `prod`, `staging` or `pre-release` | `src/test/java/io/github/piresrenan/orderhub/security/DocumentationProfileGateTest.java#retainedRefusesTheAnonymousDocumentationChainEvenWithDev`; `src/test/java/io/github/piresrenan/orderhub/api/ProductionHttpPostureTest.java#runtimeDocumentationIsAbsentEvenForAuthenticatedUsers` | The contract is public in the repository: nothing relies on hiding it. |

### 2. Authenticated caller to the data of a tenant

Every caller has a valid token here; what they may do is decided by the service that owns the data.

| # | Threat | Control | Test | What remains |
| --- | --- | --- | --- | --- |
| T8 | A caller without the permission, or from another tenant, reaches an operation | Every operation is checked by its owner service; absent and foreign resources answer alike | `src/test/java/io/github/piresrenan/orderhub/development/NegativeAuthorizationMatrixE2ETest.java#everyRefusalIsTheOneTheContractDeclaresAndNothingIsChanged`; `src/test/java/io/github/piresrenan/orderhub/development/NegativeAuthorizationMatrixE2ETest.java#everyOperationOfTheStoredContractHasExactlyOneRowOrOneException` | A member of the tenant may see another error code than an outsider: it tells them only what they already know, that they are a member. |

### 3. OrderHub to the issuer and its public keys

The issuer decides who the caller is. Its answers are still read as untrusted input.

| # | Threat | Control | Test | What remains |
| --- | --- | --- | --- | --- |
| T1 | A forged token, or a token signed with another algorithm than the issuer declares (`none`, `HS256`, a key of the other family) | The algorithm comes from the configuration of the issuer, never from the token; the list is closed (`ML-DSA-87`, `RS256`) | `src/test/java/io/github/piresrenan/orderhub/security/adapter/in/authentication/jwt/IssuerJwtDecoderAlgorithmsTest.java#noneIsRefusedAndNamed`; `src/test/java/io/github/piresrenan/orderhub/security/adapter/in/authentication/jwt/IssuerJwtDecoderAlgorithmsTest.java#aKeyOfTheOtherFamilyNeverVerifies` | A provider that signs a false token is trusted (see [Known limits](#known-limits)). |
| T2 | A token with one byte changed, a wrong signature length or an unknown critical header | Strict signature verification and format check of the ML-DSA-87 key and signature | `src/test/java/io/github/piresrenan/orderhub/security/adapter/in/authentication/jwt/IssuerJwtDecoderAlgorithmsTest.java#aSignatureHeaderOrPayloadChangedByOneByteIsRefused`; `src/test/java/io/github/piresrenan/orderhub/security/adapter/in/authentication/jwt/IssuerJwtDecoderAlgorithmsTest.java#anUnknownCriticalHeaderIsRefused` | The ML-DSA-87 check is a small amount of our own code around the JDK, until a stable library offers it. |
| T3 | A valid token of another issuer or for another audience, an expired token or one not yet valid | Exact issuer, required audience and mandatory expiry, before any identity lookup | `src/test/java/io/github/piresrenan/orderhub/security/SecurityRealJwtHttpBoundaryTest.java#rejectsRealJwtFromUnexpectedIssuerBeforeIdentityResolution`; `src/test/java/io/github/piresrenan/orderhub/security/SecurityRealJwtHttpBoundaryTest.java#rejectsRealJwtForUnexpectedAudienceBeforeIdentityResolution`; `src/test/java/io/github/piresrenan/orderhub/security/SecurityRealJwtHttpBoundaryTest.java#rejectsExpiredRealJwtBeforeIdentityResolution` | A stolen token works until it expires, unless the binding of its user is revoked: the application asks no revocation list. |
| T4 | A private key published in the key set of an issuer | A key set with private material of any family is refused as a whole | `src/test/java/io/github/piresrenan/orderhub/security/adapter/in/authentication/jwt/PublicKeySetReaderTest.java#aSetCarryingPrivateMaterialOfAnyFamilyIsRefusedWhole` | The provider has to replace the exposed key. Keys already held keep working for at most one hour. |
| T5 | The key endpoint is slow, endless, redirecting, oversized or down, and holds a request thread | 3.5 s for the whole exchange, 64 KiB, no redirect, one fetch per 30 s window; `503` with `Retry-After` when no key is known | `src/test/java/io/github/piresrenan/orderhub/security/JwkRetrievalHttpBoundaryTest.java#stalledKeyServerIsCutOffByTheResponseDeadline`; `src/test/java/io/github/piresrenan/orderhub/security/JwkRetrievalHttpBoundaryTest.java#oversizedKeySetIsRefused`; `src/test/java/io/github/piresrenan/orderhub/security/JwkRetrievalHttpBoundaryTest.java#redirectIsNotFollowed`; `src/test/java/io/github/piresrenan/orderhub/security/adapter/in/authentication/jwt/KeyFetchGroupsTest.java#anEndpointWithoutAPostQuantumGroupIsNotRead` | With no key held and the issuer down, every authenticated request gets `503` until it returns. A gateway in front of an outside issuer can replace its keys. |
| T6 | A caller invents `kid` values to make the server call the issuer | Unknown `kid` is a `401` and causes at most one extra fetch per window | `src/test/java/io/github/piresrenan/orderhub/security/JwkRetrievalHttpBoundaryTest.java#fiftyUnknownKeyIdsCauseAtMostOneExtraFetchPerWindow` | One extra request per window still reaches the issuer. |
| T7 | Plain `http` key endpoint on the network | Startup refuses `http` outside loopback | `src/test/java/io/github/piresrenan/orderhub/security/JwkRetrievalHttpBoundaryTest.java#plainHttpKeyEndpointOutsideLoopbackDoesNotStart` | Plain `http` to the loopback address stays possible, for development. |

### 4. OrderHub to the database, migrations included

Two accounts: the application serves requests, the owner only migrates.

| # | Threat | Control | Test | What remains |
| --- | --- | --- | --- | --- |
| T20 | The database server is replaced, or its connection is read or altered on the network | `sslmode=verify-full` and `channelBinding=require`: the certificate must come from the expected authority and name, for the application, the migration and the first-operator command | `src/test/java/io/github/piresrenan/orderhub/platform/tls/DatabaseTransportProfileTest.java#theRetainedMigrationConnectsWithinTheProfileAndRefusesAWeakerUrl`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/DatabaseTransportProfileTest.java#aCertificateOfAnotherAuthorityIsRefused`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/DatabaseTransportProfileTest.java#aCertificateForAnotherNameIsRefused` | The authority that signs the database certificate is trusted entirely: its key must be protected. |
| T14 | The application account is used to erase or alter evidence, or to change the schema | Two accounts: the application cannot truncate, update or delete the audit tables or alter the schema, and the triggers also stop the owner from truncating | `src/test/java/io/github/piresrenan/orderhub/migration/DatabaseAccountsTest.java#applicationAccountCannotTruncateUpdateOrDeleteEvidenceNorChangeTheSchema`; `src/test/java/io/github/piresrenan/orderhub/migration/DatabaseAccountsTest.java#everyEvidenceTableRefusesTruncateEvenForTheOwner` | The account can write the rows of every tenant: the isolation between tenants is enforced by the code, not by the database. |
| T15 | A permission is missing or surplus in a new migration | The granted permissions equal a table written in the test; an unlisted table fails | `src/test/java/io/github/piresrenan/orderhub/migration/DatabaseAccountsTest.java#catalogPermissionsEqualTheMatrixWrittenHereAndAnUnlistedTableFails` | An error written in both tables, the granted and the expected one, passes: a person reviews the difference. |
| T16 | The application starts against a schema that is behind it | The schema guard refuses a pending or failed migration | `src/test/java/io/github/piresrenan/orderhub/migration/SchemaVersionGuardTest.java#aPendingMigrationIsRefusedAndTheMessageNamesTheMissingVersions` | The check runs at start, not while the application is running. |
| T17 | A released migration is edited in place | The bytes of every accepted migration are fixed by digest | `src/test/java/io/github/piresrenan/orderhub/migration/FrozenMigrationBytesTest.java#everyAcceptedMigrationAndTheBaselineKeepTheirBytes` | It covers the files of the repository, not a change made by hand in a database. |

### 5. One-time credentials and the first-operator ceremony

Whoever holds one of these gains an identity or a role, so they are short-lived and work once.

| # | Threat | Control | Test | What remains |
| --- | --- | --- | --- | --- |
| T11 | A one-time credential is guessed, replayed or recovered from the database | 256 bits of entropy, SHA-384 digest stored, one consumption, a short lifetime, a replay returns no credential | `src/test/java/io/github/piresrenan/orderhub/workforce/application/StaffProvisioningIssuanceServiceTest.java#createdOperationIssuesExactlyOneBase64UrlCredentialAndPersistsOnlyItsDigest`; `src/test/java/io/github/piresrenan/orderhub/workforce/application/StaffProvisioningIssuanceServiceTest.java#replayRecognizesSameCanonicalRequestWithoutReturningAnotherCredential`; `src/test/java/io/github/piresrenan/orderhub/workforce/adapter/out/persistence/postgresql/PostgreSqlStaffProvisioningIntentConsumptionTest.java#pendingIntentCanBeConsumedExactlyOnceAndReturnsFrozenRelationship` | Whoever reads a credential in transit can use it once within its lifetime, so the delivery channel must be private. |
| T12 | An invitation outlives the window in which it should be used | Every one-time credential lives for 15 minutes | `src/test/java/io/github/piresrenan/orderhub/workforce/config/StaffProvisioningDefaultLifetimeTest.java#theStaffInvitationLivesForFifteenMinutesByDefault` | The operator can raise the setting: the application has no upper limit for it. |
| T13 | An unknown or malformed credential reveals which part failed | The same bounded failure for both, with no identity lookup | `src/test/java/io/github/piresrenan/orderhub/workforce/application/StaffProvisioningConsumptionServiceTest.java#unknownProofDoesNotProbeIdentityOrAuthority`; `src/test/java/io/github/piresrenan/orderhub/workforce/application/StaffProvisioningConsumptionServiceTest.java#malformedProofHasTheSameBoundedFailure` | As in T9, response times are not equalized. |
| T9 | A user whose credential is expired learns more than one whose credential is unknown | Both get the same refusal | `src/test/java/io/github/piresrenan/orderhub/development/NegativeAuthorizationMatrixE2ETest.java#anExpiredCredentialGetsTheSameRefusalAsAnUnknownOne` | Response times are not equalized; with 256 random bits there is nothing to enumerate. |
| T25 | The first-operator ceremony runs twice, or for a second person | One durable state in the database: the same request gets the same answer, any other is refused, and an existing platform authority closes the ceremony | `src/test/java/io/github/piresrenan/orderhub/bootstrap/FirstOperatorBootstrapCommandTest.java#completesOnceAndSeparateProcessesReplayOrRejectWithoutMutation`; `src/test/java/io/github/piresrenan/orderhub/bootstrap/FirstOperatorBootstrapPostgreSqlTest.java#existingPlatformAuthorityFailsClosed` | Whoever runs the command first with the database credential becomes the operator: run it right after the first migration. |
| T26 | The receipt of the ceremony names an identity of an unknown issuer, or carries more than it should | Only a configured issuer, and strict JSON with exactly two fields | `src/test/java/io/github/piresrenan/orderhub/bootstrap/FirstOperatorBootstrapCommandTest.java#rejectsUnusableInputAndUntrustedIssuerWithoutMutation` | The deployment protects the receipt file. It holds no secret, but another subject in it would name another person. |

### Across every boundary

Configuration, logs and the repository itself.

| # | Threat | Control | Test | What remains |
| --- | --- | --- | --- | --- |
| T19 | The application starts outside the transport profile | The guard refuses a JVM, a listener or a database URL outside the profile | `src/test/java/io/github/piresrenan/orderhub/security/transport/TlsProfileGuardTest.java#aGroupOutsideTheProfileIsRefusedWithTheKeyAndTheExpectedValue`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedStartupProfileTest.java#theRetainedApplicationDoesNotStartWithoutThePropertiesOfTheEntryPoint` | The check reads the settings of the JVM and of the listener; what the ingress in front accepts is configured there. |
| T22 | A credential or key reaches a log or an error message | No URL, user name or password in the output of a command, the guard or a startup failure | `src/test/java/io/github/piresrenan/orderhub/migration/MigrateCommandTest.java#aFailureExitsNonZeroAndPrintsNeitherUrlNorCredentials`; `src/test/java/io/github/piresrenan/orderhub/security/transport/TlsProfileGuardTest.java#theMessageNeverCarriesTheUrlOrTheCredential`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedHttpsFailClosedTest.java#refusesMalformedKeyWithoutLeakingIt` | The ingress, the database and the platform keep their own logs, with their own rules. |
| T24 | A secret is committed | `.env.example` has no password, and a required check scans the whole history | `src/test/java/io/github/piresrenan/orderhub/platform/SecurityDocumentsTest.java#theExampleEnvironmentFileCarriesNoPassword`; `src/test/java/io/github/piresrenan/orderhub/platform/SecurityDocumentsTest.java#theRequiredCheckScansTheWholeHistoryForSecrets` | The scan knows the common forms of a secret; an unusual one can pass. |

## Known limits

- **Separation of duties does not exist in 1.0.0.** Only the constraint contract exists, with no implementation, so nothing
  stops one person from holding two roles whose combination an organization would forbid. Memberships refuse an
  actor changing their own state; role self-assignment is limited only by the privileged-role permission. An
  organization that needs the rule enforces it outside the application until a constraint is added.
- **Attempts against the two bootstrap routes are limited at the edge**, not in the application. The routes take a
  verified token and a one-time credential of 256 bits; put a rate limit in front of them in the ingress or the
  gateway of the deployment.
- **Certificates are ECDSA on P-384, not ML-DSA.** The Java platform does not authenticate TLS with ML-DSA yet. The
  change is tracked in the JDK as JDK-8381641; when a release that includes it is the platform of OrderHub, the
  certificates change with it.
- **`RS256` stays in the list of token algorithms** while a configured issuer signs with it. A quantum computer able to break
  RSA could forge such tokens. Configure `ML-DSA-87` alone as soon as the issuer offers it.
- **Compromised identity provider.** OrderHub trusts the keys its provider publishes. A provider that signs a token for
  an identity still has to find an internal user bound to that exact issuer and subject.
