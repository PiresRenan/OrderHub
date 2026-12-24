# ADR-0029 — Token algorithms, key retrieval and transport profile

Status: ACCEPTED. The status becomes TESTED only with the qualification evidence of the implementation.

Task: OH-035, issues [#69](https://github.com/PiresRenan/OrderHub/issues/69),
[#70](https://github.com/PiresRenan/OrderHub/issues/70) and [#79](https://github.com/PiresRenan/OrderHub/issues/79).

Amends [ADR-0023](ADR-0023-retained-https-transport-boundary.md): its "Protocols" row (JDK defaults, TLS 1.3 and
1.2) is replaced by the profile in section 4.

This record describes a product aligned with the NSA CNSA 2.0 suite choices (ML-DSA-87, ML-KEM-1024, SHA-384,
AES-256). It does not claim certification, approval or accreditation by any body.

## Context

Until now the JWT decoder took whatever algorithm Spring Security defaulted to, and fetched the public keys with
the library defaults: 30 s timeouts, no ceiling on the answer, no limit on how often a token with an invented `kid`
may force a new fetch. When the key endpoint was down, the failure escaped as a `500`. Transport used the JDK
defaults, and the database connection carried no TLS requirement.

The libraries available today do not know ML-DSA in JWTs:

- the stable Nimbus JOSE+JWT (10.x) has no ML-DSA algorithm and silently drops a JWK of type `AKP` (RFC 9964)
  from a key set;
- Spring Security 7.2 has no ML-DSA in its algorithm enumeration;
- the JDK 25 has `Signature` and `KeyFactory` for `ML-DSA-87`, and the TLS key exchange groups `MLKEM1024` and
  `SecP384r1MLKEM1024`, but no ML-DSA signature scheme in TLS (JDK-8381641 landed on the main line after JDK 27).

A test on the JDK 25 build used by the image showed that the pure `MLKEM1024` group is not negotiated even when
listed in `jdk.tls.namedGroups`; only the hybrid `SecP384r1MLKEM1024` is. It also showed that `KeyFactory`
accepts an ML-DSA public key that is too short, so the length must be checked by our own code.

## Decision

### 1. Closed list of token algorithms, declared per issuer

`orderhub.security.jwt.algorithms` (and the same key on every additional issuer) is mandatory. The only accepted
values are `ML-DSA-87` and `RS256`. An empty, unknown or repeated list stops the application at start. The
algorithm comes from the issuer's configuration, never from the token: a token whose header names another
algorithm is rejected with a cause that names it, and an RSA key never verifies an `ML-DSA-87` token or the
reverse. `none` and the HMAC family are therefore not reachable. `RS256` stays because the current identity
provider and Amazon Cognito sign with it; it leaves the list when no configured issuer needs it.

### 2. ML-DSA-87 read by our own code until the library does it

One fetch of the key set serves both families. Nimbus parses the classical keys; a small reader of ours parses
the `AKP` keys and checks only their format (RFC 9964): `kty` is `AKP`, `alg` is present and equal to
`ML-DSA-87`, and `pub` decodes to exactly 2592 bytes. A set that carries a private part (`priv`) is refused whole,
with a log line that never shows the key. A key of another type is ignored, as today. The signature is checked
by the JDK `Signature` with an empty context after the length is confirmed to be 4627 bytes. Issuer, audience,
dates and token type follow the existing validation path.

This code leaves the repository when a stable Nimbus release reads `AKP` keys and verifies ML-DSA, which has no
date today. The same change updates this record.

The larger JWS (a 4627-byte signature makes the token about 7 KB) needs `server.max-http-request-header-size`
raised from the 8 KB default to 16 KB.

### 3. Bounded key retrieval

The key source is ours, built on the JDK `HttpClient`: up to 1 s to connect and 3.5 s in total for the whole
exchange (connection, headers and body: the deadline is the sum of the two configured budgets, 1 s and 2.5 s, so a
fast connection leaves the remainder to the response), status `200` only, no redirect followed, at most 64 KiB, cut while reading. The
configured deadlines are validated and their sum may not exceed 5 s. Around it sits the Nimbus chain: a 5 minute
cache with refresh ahead, a 2 s wait for a fetch already running, and a 1 h tolerance with the issuer down.

At most one fetch happens per window: 30 s after a fetch that succeeds, 5 s after one that fails, so a replica whose
first fetch hit a network hiccup recovers quickly and a dead issuer is still probed at most 12 times a minute. The Nimbus `RateLimitedJWKSetSource` (10.9.1) lets two through per
window: the first call opens the window with a counter of one and the next call decrements it instead of being
refused. We use a limiter of ours that admits one.

Answers: with no key held, because the issuer is down or publishes none, `503` `authentication-unavailable` with
`Retry-After: 5`; before this change the exception escaped as `500`. An unknown `kid` while keys are held is always
`401`, also when the window is spent: whoever invents a `kid` cannot cause a `503`.

`jwk-set-uri` with `http` is accepted only for loopback; any other `http` address stops the start, for the primary
issuer and for every additional one.

### 4. Transport profile

TLS 1.3 only, cipher `TLS_AES_256_GCM_SHA384`, groups `MLKEM1024` and `SecP384r1MLKEM1024` (today the JDK negotiates
the hybrid; the pure group is used by itself when the JDK enables it), and the one signature `ecdsa_secp384r1_sha384`.
The settings are JVM properties set in the image `ENTRYPOINT`, so one place covers the server, the public-key fetch
and the database connection. In the `retained` profile the application reads the effective values at start and refuses
anything outside the profile, and no setting widens it. An outside issuer that offers neither group is reached through
a gateway of the operator: `jwk-set-uri` names the gateway, which offers the profile and fetches the keys from the
issuer, while the `issuer` value does not change. The gateway can replace the keys, so it belongs to the trust
boundary of the issuer. The database URL must carry `sslmode=verify-full`, `channelBinding=require` and `sslrootcert`
in `retained`, and no parameter that replaces that verification. The `migrate` and first-operator commands refuse the
same settings before they open a connection.

### 5. P-384 certificates and when to change them

Certificates are ECDSA P-384, and so are the signatures on them (`ecdsa_secp384r1_sha384`). The authority and the name
of a certificate are verified by default, the kind of its key is not, so two more JVM properties accept this signature
only (`jdk.tls.client.SignatureSchemes` and `jdk.tls.server.SignatureSchemes`): a database or a key endpoint with
another certificate is refused in the handshake. A listener whose own certificate has another key does not start,
because otherwise every probe would fail and no message would say why. ML-DSA in TLS certificates waits for the JDK
(JDK-8381641 and later). Trigger to revisit: the first JDK release in the supported line with the `mldsa` TLS
signature schemes, or a signer in the production chain that issues ML-DSA. Until then the limitation is known and
written in the operations guide.

## Alternatives rejected

- **Bouncy Castle** (provider or `bctls`): a large body of third-party code and a history of security fixes in 2026,
  to gain a protection that only matters against a quantum computer that does not exist yet. The JDK covers the key exchange and the signature we need.
- **OpenSSL through the Foreign Function API** in Tomcat: adds a native library to ship and patch, and the
  Tomcat artifact for it is not part of the embedded Tomcat. No end-to-end evidence with ML-DSA exists.
- **Waiting for the Nimbus 11.0**: no date, and it needs the Bouncy Castle for ML-DSA.
- **A setting that widens the groups for one issuer**: the JDK `HttpClient` drops the groups it is given and puts those
  of the JVM back on every TLS engine, so one connection can only be widened by wrapping the whole engine in code of
  our own. A gateway does the same without code and keeps every connection of the application inside the profile.
- **Accepting the algorithm named in the token header**: it makes the token pick the verification path.

## Consequences

- Every configuration site gains `algorithms`; a deployment without it does not start.
- The BFF follows in its own change with the new OrderHub commit.
- Evidence: unit and HTTP tests against a local key server (down, slow to connect, trickling bytes, oversize,
  redirect, broken JSON, concurrency, rotation), the official RFC 9964 example, and mutation checks listed in the
  qualification report.
