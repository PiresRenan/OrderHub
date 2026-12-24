package io.github.piresrenan.orderhub.telemetry;

import java.io.IOException;

import org.springframework.boot.logging.StackTracePrinter;
import org.springframework.boot.logging.StandardStackTracePrinter;

/**
 * Stack traces of the structured console: exception classes and lines, never messages. A database message may carry
 * the values of a row.
 */
final class MessageFreeStackTraces implements StackTracePrinter {

    private final StackTracePrinter delegate =
            StandardStackTracePrinter.rootLast().withFormatter(failure -> failure.getClass().getName());

    @Override
    public void printStackTrace(Throwable throwable, Appendable out) throws IOException {
        delegate.printStackTrace(throwable, out);
    }
}
