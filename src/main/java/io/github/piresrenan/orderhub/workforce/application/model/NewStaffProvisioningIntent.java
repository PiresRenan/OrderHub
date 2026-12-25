package io.github.piresrenan.orderhub.workforce.application.model;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Durable facts required to establish one Staff provisioning intent.
 *
 * <p>The raw one-time provisioning secret is deliberately absent. Persistence
 * receives only its SHA-384 digest.</p>
 */
public record NewStaffProvisioningIntent(
        UUID intentId,
        UUID tenantId,
        byte[] secretDigest,
        UUID issuedByUserId,
        UUID departmentId,
        UUID positionId,
        String initialRoleCode,
        UUID operationId,
        byte[] requestFingerprint,
        OffsetDateTime expiresAt,
        UUID correlationId,
        String staffLabel) {

    private static final int SHA_384_BYTES = 48;

    /** An intent without a label. */
    public NewStaffProvisioningIntent(UUID intentId, UUID tenantId, byte[] secretDigest, UUID issuedByUserId,
            UUID departmentId, UUID positionId, String initialRoleCode, UUID operationId, byte[] requestFingerprint,
            OffsetDateTime expiresAt, UUID correlationId) {
        this(intentId, tenantId, secretDigest, issuedByUserId, departmentId, positionId, initialRoleCode, operationId,
                requestFingerprint, expiresAt, correlationId, null);
    }

    public NewStaffProvisioningIntent {

        requireIdentifier(
                intentId,
                "Provisioning intent ID");

        requireIdentifier(
                tenantId,
                "Tenant ID");

        requireDigest(
                secretDigest,
                "Provisioning secret digest");

        requireIdentifier(
                issuedByUserId,
                "Issuing User ID");

        requireIdentifier(
                departmentId,
                "Department ID");

        requireIdentifier(
                positionId,
                "Position ID");

        if (initialRoleCode != null
                && initialRoleCode.isBlank()) {

            throw new IllegalArgumentException(
                    "Initial role code must not be blank");
        }

        requireIdentifier(
                operationId,
                "Operation ID");

        requireDigest(
                requestFingerprint,
                "Request fingerprint");

        if (expiresAt == null) {
            throw new IllegalArgumentException(
                    "Provisioning intent expiry is required");
        }

        requireIdentifier(
                correlationId,
                "Correlation ID");

        secretDigest =
                secretDigest.clone();

        requestFingerprint =
                requestFingerprint.clone();
    }

    /** The label is personal data and never reaches a log through this text. */
    @Override
    public String toString() {
        return "NewStaffProvisioningIntent[intentId=" + intentId + ", tenantId=" + tenantId + "]";
    }

    /** Returns a defensive digest copy so callers cannot alter the durable proof request. */
    @Override
    public byte[] secretDigest() {
        return secretDigest.clone();
    }

    /** Returns a defensive fingerprint copy so issuance identity cannot be mutated by callers. */
    @Override
    public byte[] requestFingerprint() {
        return requestFingerprint.clone();
    }

    /** Rejects missing internal selectors before persistence or canonical fingerprint construction. */
    private static void requireIdentifier(
            UUID value,
            String label) {

        if (value == null) {
            throw new IllegalArgumentException(
                    label + " is required");
        }
    }

    /** Rejects malformed digest material before durable proof lookup or creation. */
    private static void requireDigest(
            byte[] value,
            String label) {

        if (value == null) {
            throw new IllegalArgumentException(
                    label + " is required");
        }

        if (value.length != SHA_384_BYTES) {
            throw new IllegalArgumentException(
                    label + " must contain 48 bytes");
        }
    }
}
