package io.github.piresrenan.orderhub.privacy.adapter.out.transaction;

import java.util.Objects;
import java.util.function.Supplier;

import org.springframework.transaction.support.TransactionTemplate;

import io.github.piresrenan.orderhub.privacy.application.port.out.ErasureTransaction;

/** Spring transaction around one erasure. */
public final class SpringErasureTransaction implements ErasureTransaction {

    private final TransactionTemplate template;

    /** Takes the configured template. */
    public SpringErasureTransaction(TransactionTemplate template) {
        this.template = Objects.requireNonNull(template, "template");
    }

    @Override
    public <T> T execute(Supplier<T> work) {
        return template.execute(status -> work.get());
    }
}
