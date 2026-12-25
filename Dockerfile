# OrderHub application image.
#
# Base images are pinned by immutable OCI index digest while retaining their
# human-readable Temurin version tags. Platform selection is performed by the
# build command so the Dockerfile is not unnecessarily tied to one CPU
# architecture.

# Date of the Ubuntu archive snapshot used for operating system packages. The
# Temurin images are rebuilt only now and then, so they lack recent security
# fixes; installing from a fixed archive date gives the same result on any day
# without pinning exact package versions. Change the date when a scan asks for
# newer fixes.
ARG UBUNTU_SNAPSHOT=20261223T120000Z

FROM eclipse-temurin:25.0.5.1_2-jdk-resolute@sha256:0b7981c0306dc94e3ecb33daa687a2c0f6f9b8f47b099c0b5f808e2cd84ebbd2 AS build

ARG UBUNTU_SNAPSHOT

WORKDIR /workspace

# Maven Wrapper 3.3.4 expects an unzip implementation when consuming the
# repository-pinned ZIP distribution. Without it, the Unix wrapper falls back
# to the TAR.GZ distribution, whose bytes intentionally do not match the
# repository-pinned ZIP SHA-256.
#
# This package exists only in the disposable builder stage and is never copied
# into the OrderHub runtime image. Operating system packages come from the
# archive snapshot declared at the top of this file.
RUN apt-get --snapshot "${UBUNTU_SNAPSHOT}" update \
    && apt-get --snapshot "${UBUNTU_SNAPSHOT}" upgrade --yes \
    && apt-get --snapshot "${UBUNTU_SNAPSHOT}" install \
        --yes \
        --no-install-recommends \
        unzip \
    && rm -rf /var/lib/apt/lists/*

# Copy dependency descriptors before application sources so source-only changes
# can reuse the Maven dependency layer/cache.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./

# The repository pins the Maven distribution and its SHA-256 through the Maven
# Wrapper. BuildKit retains downloaded Maven artifacts outside the final image.
RUN chmod 0555 mvnw

RUN --mount=type=cache,id=orderhub-maven,target=/root/.m2,sharing=locked \
    ./mvnw \
        --batch-mode \
        --no-transfer-progress \
        dependency:go-offline

# Production sources are copied only after dependency resolution.
COPY src/main/ src/main/

# Container packaging intentionally does not replace CI verification.
#
# Tests run through `mvn clean verify` before image publication. Running them
# inside `docker build` would later require exposing Docker/Testcontainers to
# the image builder and would incorrectly couple verification to packaging.
RUN --mount=type=cache,id=orderhub-maven,target=/root/.m2,sharing=locked \
    ./mvnw \
        --batch-mode \
        --no-transfer-progress \
        -Dmaven.test.skip=true \
        package \
    && jar_file="$(find target \
            -maxdepth 1 \
            -type f \
            -name 'orderhub-*.jar' \
            ! -name '*-sources.jar' \
            ! -name '*-javadoc.jar' \
            -print \
            -quit)" \
    && test -n "${jar_file}" \
    && cp "${jar_file}" application.jar \
    && java -Djarmode=tools \
        -jar application.jar \
        extract \
        --layers \
        --destination extracted


FROM eclipse-temurin:25.0.5.1_2-jre-resolute@sha256:1e7c7628a7039379d9c207e91f9532e13cfae43482c2f5c82b6efc901a0d853f AS runtime

ARG UBUNTU_SNAPSHOT
ARG APP_VERSION=1.0.0
ARG VCS_REF=development

LABEL org.opencontainers.image.title="OrderHub" \
      org.opencontainers.image.description="B2B multi-tenant order management platform" \
      org.opencontainers.image.version="${APP_VERSION}" \
      org.opencontainers.image.revision="${VCS_REF}" \
      org.opencontainers.image.source="https://github.com/PiresRenan/OrderHub"

# Security fixes for the operating system packages, from the same archive
# snapshot as the builder stage. The package lists are removed afterwards.
# The Ubuntu base also ships pebble, a service manager OrderHub does not use:
# it belongs to no package, so no upgrade ever fixes it, and it is removed.
RUN apt-get --snapshot "${UBUNTU_SNAPSHOT}" update \
    && apt-get --snapshot "${UBUNTU_SNAPSHOT}" upgrade --yes \
    && rm -rf /var/lib/apt/lists/* \
    && rm -f /usr/bin/pebble

# Fixed UID/GID avoids depending on dynamically allocated identities and gives
# Kubernetes securityContext a stable identity to enforce later.
RUN groupadd \
        --system \
        --gid 10001 \
        orderhub \
    && useradd \
        --system \
        --uid 10001 \
        --gid 10001 \
        --no-create-home \
        --home-dir /nonexistent \
        --shell /usr/sbin/nologin \
        orderhub

WORKDIR /application

# Each Spring Boot logical layer becomes an OCI layer. Dependencies therefore
# remain reusable when only OrderHub application code changes.
COPY --from=build --chown=10001:10001 /workspace/extracted/dependencies/ ./
COPY --from=build --chown=10001:10001 /workspace/extracted/spring-boot-loader/ ./
COPY --from=build --chown=10001:10001 /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=10001:10001 /workspace/extracted/application/ ./

USER 10001:10001

# 8080: local/development HTTP (no profile). 8443: retained HTTPS listener
# enabled by the retained profile with externally mounted TLS material.
EXPOSE 8080 8443

# Java remains PID 1 through exec-form ENTRYPOINT so Docker/Kubernetes SIGTERM
# reaches the JVM directly and can trigger Spring Boot's graceful shutdown.
#
# The -D properties are the transport profile (ADR-0029): TLS 1.3 only for the
# connections this JVM opens, one cipher suite, ML-KEM-1024 key exchange and
# ECDSA P-384 signatures.
# They sit in the entry point so they also apply to the migrate and the
# first-operator commands, which pass their command as the first argument. The
# retained profile refuses to start when they are missing.
#
# -XX:MaxRAMPercentage=50 sizes the heap from the container memory limit, and
# -XX:+ExitOnOutOfMemoryError ends the process when the heap is exhausted so the
# orchestrator restarts it (see docs/operations/configuration.md).
STOPSIGNAL SIGTERM

ENTRYPOINT ["java", "-Djdk.tls.namedGroups=MLKEM1024,SecP384r1MLKEM1024", "-Djdk.tls.client.protocols=TLSv1.3", "-Djdk.tls.client.cipherSuites=TLS_AES_256_GCM_SHA384", "-Djdk.tls.server.cipherSuites=TLS_AES_256_GCM_SHA384", "-Djdk.tls.client.SignatureSchemes=ecdsa_secp384r1_sha384", "-Djdk.tls.server.SignatureSchemes=ecdsa_secp384r1_sha384", "-XX:MaxRAMPercentage=50", "-XX:+ExitOnOutOfMemoryError", "-jar", "application.jar"]