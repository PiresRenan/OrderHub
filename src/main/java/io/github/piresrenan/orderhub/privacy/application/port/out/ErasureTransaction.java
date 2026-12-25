package io.github.piresrenan.orderhub.privacy.application.port.out;

import java.util.function.Supplier;

/** Runs the whole erasure in one transaction. */
public interface ErasureTransaction {

    /** Commits when the work returns and rolls back when it throws. */
    <T> T execute(Supplier<T> work);
}
