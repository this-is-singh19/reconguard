package io.reconguard.reconciliation.tenant;

/**
 * G1.7: marks the current thread as a cross-tenant system job (the stale-leg sweeper). Row-level security lets such a
 * transaction see all tenants. A thread-local flag, not a tenant id value, so a request header can never switch it on.
 */
public final class SystemScope {

    private static final ThreadLocal<Boolean> ACTIVE = new ThreadLocal<>();

    private SystemScope() {
    }

    public static boolean isActive() {
        return Boolean.TRUE.equals(ACTIVE.get());
    }

    /** Runs the task in system scope. Open the transaction inside the task: the scope is read when it begins. */
    public static void run(Runnable task) {
        Boolean previous = ACTIVE.get();
        ACTIVE.set(Boolean.TRUE);
        try {
            task.run();
        } finally {
            if (previous == null) {
                ACTIVE.remove();
            } else {
                ACTIVE.set(previous);
            }
        }
    }
}
