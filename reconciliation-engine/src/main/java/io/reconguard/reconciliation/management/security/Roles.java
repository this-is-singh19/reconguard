package io.reconguard.reconciliation.management.security;

/** D4: management API roles (authorities are {@code ROLE_<name>}, taken from the JWT {@code roles} claim). */
public final class Roles {
    public static final String VIEWER = "RECON_VIEWER";
    public static final String ADMIN = "RECON_ADMIN";

    /** Read access: viewers and admins. */
    public static final String CAN_READ = "hasAnyRole('RECON_VIEWER','RECON_ADMIN')";
    /** Write access: admins only. */
    public static final String CAN_WRITE = "hasRole('RECON_ADMIN')";

    private Roles() {
    }
}
