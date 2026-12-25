package io.github.piresrenan.orderhub.authorization.application.port.in.provisioning;

import java.util.Objects;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionEnvelope;

/**
 * Authorization-owned initial governance role, the exact workforce ceiling it requires and the ceiling of the
 * operations position, the union of the functional roles (ADR-0026).
 */
public record ColdStartStaffRole(String code, PermissionEnvelope envelope, PermissionEnvelope operationsEnvelope) {
    public ColdStartStaffRole {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(envelope, "envelope");
        Objects.requireNonNull(operationsEnvelope, "operationsEnvelope");
    }
}
