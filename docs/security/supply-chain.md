# Supply chain monitoring

OrderHub watches its dependencies and its container image so that a known vulnerability is seen when it is published,
not when it is exploited.

## What is watched

| What | How | Result |
| --- | --- | --- |
| Maven, Docker base images and GitHub Actions | Dependabot, monthly, grouped, each new version after a 7-day cooldown (`.github/dependabot.yml`) | A notice pull request per ecosystem |
| Dependencies added or changed in a pull request | Dependency review (`.github/workflows/dependency-review.yml`) | Fails on a HIGH or CRITICAL advisory |
| The container image | Trivy in Platform CI (`scripts/scan-image.sh`) | Fails on a HIGH or CRITICAL vulnerability that has a fix |
| The image and its base images, without a code change | Weekly workflow (`.github/workflows/scheduled-security.yml`) | Same rule for the image; the two bases are only reported |

The Maven build also enforces, in the `validate` phase, with the Maven Enforcer plugin (version managed by Spring Boot):
dependency convergence, a JDK in `[25,26)`, bytecode for Java 25, Maven `[3.9.16,4)`, no repeated dependency version in
the POM, and OrderHub's own `url`, license, developer and `scm` address instead of the ones it would inherit from the
Spring Boot parent. A convergence conflict is resolved by managing the higher version in `dependencyManagement` with
the reason written next to it, never by excluding the rule.

Vulnerabilities that have no fix yet cannot be acted on, so they never fail a scan. They are listed in the log and in
the job summary of the run, to be read.

What counts is the image that ships. A flaw in a base image is fixed in the `Dockerfile`: operating system packages are
upgraded from the archive snapshot, and a program that OrderHub does not use is removed. `pebble`, a service manager the
Ubuntu base includes outside any package, is removed for that reason.

Scheduled workflows and Dependabot run only from the default branch of the repository. Until that branch carries them,
the pull request checks above are the ones that run. The manual start of the weekly workflow is also offered only once the
file is on the default branch.

For Maven, GitHub's dependency review sees only the dependencies written in `pom.xml`. The transitive ones are covered by
the image scan, on every pull request and every week.

## Updates

A Dependabot pull request is a notice, not a change to merge: its content goes into a task pull request, with the
usual review. The branch policy accepts `dependabot/<ecosystem>/...` branches only from `dependabot[bot]`.

## Exceptions

An advisory that cannot be fixed yet may be excepted from the image scan in `security/scan-exceptions.txt`, one line
per exception, `<ID> exp:YYYY-MM-DD`, with the reason in a comment above it.

- The exception is proposed in a pull request and decided there, by the reviewer of that pull request.
- The date is at most 30 days after the day the scan runs (`scripts/check-scan-exceptions.sh` refuses anything else).
- A date that has passed is not an error: the scanner stops ignoring the advisory and reports it again. Remove the
  line, or fix the dependency.

For a dependency review finding without a fix, the same rule holds: the advisory goes in `allow-ghsas` of the
workflow, reviewed in the pull request and removed within 30 days.
