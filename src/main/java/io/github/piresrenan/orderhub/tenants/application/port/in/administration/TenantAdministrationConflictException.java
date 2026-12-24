package io.github.piresrenan.orderhub.tenants.application.port.in.administration;

/** A Tenant already exists under the requested identifier with another name. */
public final class TenantAdministrationConflictException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public TenantAdministrationConflictException() {
        super("Tenant exists with different facts");
    }
}
