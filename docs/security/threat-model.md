# Threat model

This page lists what the design of OrderHub defends against, the control that does it and the automated test that
fails when the control is removed. It is a working document: a threat without a control, or a control without a test
that exists, is a defect of this page. A test (`SecurityDocumentsTest`) checks that every test named here exists.

It does not state that OrderHub is certified, approved or accredited by anyone. Where it speaks of the cryptographic
profile, the product is *aligned with CNSA 2.0* for the parts it controls: the key exchange, the cipher suite and the
signature algorithm of tokens. Certificates still use ECDSA on P-384, because the Java platform does not yet
authenticate TLS with ML-DSA (see [ADR-0029](../adr/ADR-0029-token-algorithms-key-retrieval-and-transport-profile.md)).

## Scope and assets

In scope: the HTTP API, the bearer-token verification, the one-time credentials, the database connection and its two
accounts, the migration step and the container image. Assets, in order of value: tenant business data and its audit
evidence; the credentials of the database accounts; the one-time credentials of staff and customers; the signing keys
of the identity provider (held by the provider, never by OrderHub); the TLS key of the listener.

Out of scope, and the responsibility of the environment: the identity provider, certificate issuance, network policy
and ingress, the managed database service and its backups, and the delivery channel of the one-time credentials. See
[the deployment section of the security overview](README.md#deployment-responsibility-and-verification).

## Threats, controls and tests

Each test is written as `path#method`.

| # | Threat | Control | Test |
| --- | --- | --- | --- |
| T1 | A forged token, or a token signed with another algorithm than the issuer declares (`none`, `HS256`, a key of the other family) | The algorithm comes from the configuration of the issuer, never from the token; the list is closed (`ML-DSA-87`, `RS256`) | `src/test/java/io/github/piresrenan/orderhub/security/adapter/in/authentication/jwt/IssuerJwtDecoderAlgorithmsTest.java#noneIsRefusedAndNamed`; `src/test/java/io/github/piresrenan/orderhub/security/adapter/in/authentication/jwt/IssuerJwtDecoderAlgorithmsTest.java#aKeyOfTheOtherFamilyNeverVerifies` |
| T2 | A token with one byte changed, a wrong signature length or an unknown critical header | Strict signature verification and format check of the ML-DSA-87 key and signature | `src/test/java/io/github/piresrenan/orderhub/security/adapter/in/authentication/jwt/IssuerJwtDecoderAlgorithmsTest.java#aSignatureHeaderOrPayloadChangedByOneByteIsRefused`; `src/test/java/io/github/piresrenan/orderhub/security/adapter/in/authentication/jwt/IssuerJwtDecoderAlgorithmsTest.java#anUnknownCriticalHeaderIsRefused` |
| T3 | A valid token of another issuer or for another audience, an expired token or one not yet valid | Exact issuer, required audience and mandatory expiry, before any identity lookup | `src/test/java/io/github/piresrenan/orderhub/security/SecurityRealJwtHttpBoundaryTest.java#rejectsRealJwtFromUnexpectedIssuerBeforeIdentityResolution`; `src/test/java/io/github/piresrenan/orderhub/security/SecurityRealJwtHttpBoundaryTest.java#rejectsRealJwtForUnexpectedAudienceBeforeIdentityResolution`; `src/test/java/io/github/piresrenan/orderhub/security/SecurityRealJwtHttpBoundaryTest.java#rejectsExpiredRealJwtBeforeIdentityResolution` |
| T4 | A private key published in the key set of an issuer | A key set with private material of any family is refused as a whole | `src/test/java/io/github/piresrenan/orderhub/security/adapter/in/authentication/jwt/PublicKeySetReaderTest.java#aSetCarryingPrivateMaterialOfAnyFamilyIsRefusedWhole` |
| T5 | The key endpoint is slow, endless, redirecting, oversized or down, and holds a request thread | Connect 1 s, whole response 2.5 s, 64 KiB, no redirect, one fetch per 30 s window; `503` with `Retry-After` when no key is known | `src/test/java/io/github/piresrenan/orderhub/security/JwkRetrievalHttpBoundaryTest.java#stalledKeyServerIsCutOffByTheResponseDeadline`; `src/test/java/io/github/piresrenan/orderhub/security/JwkRetrievalHttpBoundaryTest.java#oversizedKeySetIsRefused`; `src/test/java/io/github/piresrenan/orderhub/security/JwkRetrievalHttpBoundaryTest.java#redirectIsNotFollowed` |
| T6 | A caller invents `kid` values to make the server call the issuer | Unknown `kid` is a `401` and causes at most one extra fetch per window | `src/test/java/io/github/piresrenan/orderhub/security/JwkRetrievalHttpBoundaryTest.java#fiftyUnknownKeyIdsCauseAtMostOneExtraFetchPerWindow` |
| T7 | Plain `http` key endpoint on the network | Startup refuses `http` outside loopback | `src/test/java/io/github/piresrenan/orderhub/security/JwkRetrievalHttpBoundaryTest.java#plainHttpKeyEndpointOutsideLoopbackDoesNotStart` |
| T8 | A caller without the permission, or from another tenant, reaches an operation | Every operation is checked by its owner service; absent and foreign resources answer alike | `src/test/java/io/github/piresrenan/orderhub/development/NegativeAuthorizationMatrixE2ETest.java#everyRefusalIsTheOneTheContractDeclaresAndNothingIsChanged`; `src/test/java/io/github/piresrenan/orderhub/development/NegativeAuthorizationMatrixE2ETest.java#everyOperationOfTheStoredContractHasExactlyOneRowOrOneException` |
| T9 | A user whose credential is expired learns more than one whose credential is unknown | Both get the same refusal | `src/test/java/io/github/piresrenan/orderhub/development/NegativeAuthorizationMatrixE2ETest.java#anExpiredCredentialGetsTheSameRefusalAsAnUnknownOne` |
| T10 | A body of unbounded size exhausts memory | The body is counted in bytes while it is read, only after authentication, and the buffer grows with what arrives | `src/test/java/io/github/piresrenan/orderhub/api/RequestBodyLimitFilterTest.java#anEndlessBodyIsCutOneByteAfterTheLimit`; `src/test/java/io/github/piresrenan/orderhub/api/RequestBodyLimitFilterTest.java#theBufferStartsSmallWhateverLengthTheCallerDeclares` |
| T11 | A one-time credential is guessed, replayed or recovered from the database | 256 bits of entropy, SHA-384 digest stored, one consumption, a short lifetime, a replay returns no credential | `src/test/java/io/github/piresrenan/orderhub/workforce/application/StaffProvisioningIssuanceServiceTest.java#createdOperationIssuesExactlyOneBase64UrlCredentialAndPersistsOnlyItsDigest`; `src/test/java/io/github/piresrenan/orderhub/workforce/application/StaffProvisioningIssuanceServiceTest.java#replayRecognizesSameCanonicalRequestWithoutReturningAnotherCredential` |
| T12 | An invitation outlives the window in which it should be used | Every one-time credential lives for 15 minutes | `src/test/java/io/github/piresrenan/orderhub/workforce/config/StaffProvisioningDefaultLifetimeTest.java#theStaffInvitationLivesForFifteenMinutesByDefault` |
| T13 | An unknown or malformed credential reveals which part failed | The same bounded failure for both, with no identity lookup | `src/test/java/io/github/piresrenan/orderhub/workforce/application/StaffProvisioningConsumptionServiceTest.java#unknownProofDoesNotProbeIdentityOrAuthority`; `src/test/java/io/github/piresrenan/orderhub/workforce/application/StaffProvisioningConsumptionServiceTest.java#malformedProofHasTheSameBoundedFailure` |
| T14 | The application account is used to erase or alter evidence, or to change the schema | Two accounts: the application cannot truncate, update or delete the audit tables or alter the schema, and the triggers also stop the owner from truncating | `src/test/java/io/github/piresrenan/orderhub/migration/DatabaseAccountsTest.java#applicationAccountCannotTruncateUpdateOrDeleteEvidenceNorChangeTheSchema`; `src/test/java/io/github/piresrenan/orderhub/migration/DatabaseAccountsTest.java#everyEvidenceTableRefusesTruncateEvenForTheOwner` |
| T15 | A permission is missing or surplus in a new migration | The granted permissions equal a table written in the test; an unlisted table fails | `src/test/java/io/github/piresrenan/orderhub/migration/DatabaseAccountsTest.java#catalogPermissionsEqualTheMatrixWrittenHereAndAnUnlistedTableFails` |
| T16 | The application starts against a schema that is behind it | The schema guard refuses a pending or failed migration | `src/test/java/io/github/piresrenan/orderhub/migration/SchemaVersionGuardTest.java#aPendingMigrationIsRefusedAndTheMessageNamesTheMissingVersions` |
| T17 | A released migration is edited in place | The bytes of every accepted migration are fixed by digest | `src/test/java/io/github/piresrenan/orderhub/migration/FrozenMigrationBytesTest.java#everyAcceptedMigrationAndTheBaselineKeepTheirBytes` |
| T18 | A client is downgraded to TLS 1.2, to AES-128 or to a classical key exchange | TLS 1.3, one cipher suite and ML-KEM-1024 groups, checked at startup on what is in effect | `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedHttpsTransportTest.java#refusesATls12Client`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedHttpsTransportTest.java#refusesAClientThatOffersOnlyAes128`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedHttpsTransportTest.java#refusesAClientThatOffersOnlyX25519` |
| T19 | The application starts outside the transport profile | The guard refuses a JVM, a listener or a database URL outside the profile | `src/test/java/io/github/piresrenan/orderhub/security/transport/TlsProfileGuardTest.java#aGroupOutsideTheProfileIsRefusedWithTheKeyAndTheExpectedValue`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedStartupProfileTest.java#theRetainedApplicationDoesNotStartWithoutThePropertiesOfTheEntryPoint` |
| T20 | The database server is replaced, or its connection is read or altered on the network | `sslmode=verify-full` and `channelBinding=require`: the certificate must come from the expected authority and name | `src/test/java/io/github/piresrenan/orderhub/platform/tls/DatabaseTransportProfileTest.java#aCertificateOfAnotherAuthorityIsRefused`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/DatabaseTransportProfileTest.java#aCertificateForAnotherNameIsRefused` |
| T21 | A server certificate is accepted for the wrong name or authority on the listener | Normal PKIX and host name validation by clients | `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedHttpsTransportTest.java#rejectsClientTrustingDifferentCa`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedHttpsTransportTest.java#rejectsHostnameAbsentFromCertificateSan` |
| T22 | A credential or key reaches a log or an error message | No URL, user name or password in the output of a command, the guard or a startup failure | `src/test/java/io/github/piresrenan/orderhub/migration/MigrateCommandTest.java#aFailureExitsNonZeroAndPrintsNeitherUrlNorCredentials`; `src/test/java/io/github/piresrenan/orderhub/security/transport/TlsProfileGuardTest.java#theMessageNeverCarriesTheUrlOrTheCredential`; `src/test/java/io/github/piresrenan/orderhub/platform/tls/RetainedHttpsFailClosedTest.java#refusesMalformedKeyWithoutLeakingIt` |
| T23 | The API documentation page is open to anyone in a deployment | Anonymous documentation exists only under `dev` and never with `retained`, `production`, `prod`, `staging` or `pre-release` | `src/test/java/io/github/piresrenan/orderhub/security/DocumentationProfileGateTest.java#retainedRefusesTheAnonymousDocumentationChainEvenWithDev`; `src/test/java/io/github/piresrenan/orderhub/api/ProductionHttpPostureTest.java#runtimeDocumentationIsAbsentEvenForAuthenticatedUsers` |
| T24 | A secret is committed with the examples | `.env.example` has no password, and secret scanning runs in CI | `src/test/java/io/github/piresrenan/orderhub/platform/SecurityDocumentsTest.java#theExampleEnvironmentFileCarriesNoPassword` |

## Known limits

- **Separation of duties is not active in 1.0.0.** The constraint types exist, but none is registered, so nothing
  stops one person from holding two roles whose combination an organization would forbid. Memberships refuse an
  actor changing their own state; role self-assignment is limited only by the privileged-role permission. An
  organization that needs the rule enforces it outside the application until a constraint is registered.
- **Attempts against the two bootstrap routes are limited at the edge**, not in the application. The routes take a
  verified token and a one-time credential of 256 bits; put a rate limit in front of them in the ingress or the
  gateway of the deployment.
- **Certificates are ECDSA on P-384, not ML-DSA.** The Java platform does not authenticate TLS with ML-DSA yet. The
  change is tracked in the JDK as JDK-8381641; when a release that includes it is the platform of OrderHub, the
  certificates change with it.
- **Compromised identity provider.** OrderHub trusts the keys its provider publishes. A provider that signs a token for
  an identity still has to find an internal user bound to that exact issuer and subject.
