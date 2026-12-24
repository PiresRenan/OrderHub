# Security policy

## Reporting a vulnerability

Please report a suspected vulnerability privately, through GitHub's private vulnerability reporting: open the
**Security** tab of this repository and choose **Report a vulnerability**
(<https://github.com/PiresRenan/OrderHub/security/advisories/new>). Do not open a public issue, pull request or
discussion for it, and do not publish details before a fix is available.

Useful in a report: the affected version or commit, what an attacker needs (network position, account, privileges),
the steps to reproduce, and what is exposed or changed. A minimal proof of concept helps. Do not include real
credentials, personal data or data from a system you do not own.

What to expect:

- a confirmation that we received the report within 5 business days;
- our assessment, and whether we consider it a vulnerability, within 10 business days;
- news until it is fixed or closed, with the most severe problems first;
- once a fix is released, a published advisory that credits you if you wish.

## Supported versions

OrderHub has not published a release yet. Until it does, fixes go to the development branch; after the first
release, the latest release is the one that receives security fixes.

## What is covered

The application, its container image, its Kubernetes and Compose definitions and its CI configuration. The
[threat model](docs/security/threat-model.md) states what the design defends against and what it leaves to the
environment: the identity provider, certificate issuance, network policy, the managed database and the delivery
channel of one-time credentials. A report about one of those belongs to its owner.

OrderHub is aligned with CNSA 2.0 in the cryptographic choices it controls (see
[ADR-0029](docs/adr/ADR-0029-token-algorithms-key-retrieval-and-transport-profile.md)); that is a design
statement, not a certification.
