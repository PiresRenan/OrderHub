package io.github.piresrenan.orderhub.telemetry;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.sql.SQLException;
import java.util.regex.Pattern;

import org.springframework.boot.logging.StackTracePrinter;
import org.springframework.boot.logging.StandardStackTracePrinter;

/**
 * Stack traces of the structured console: exception classes and lines, never messages. A database message may carry
 * the values of a row. Two facts that identify a failure without quoting data follow the class: the SQLSTATE of a
 * database failure and the path that a {@link FileSystemException} carries.
 */
final class MessageFreeStackTraces implements StackTracePrinter {

    private static final Pattern SQLSTATE = Pattern.compile("[0-9A-Z]{5}");

    private final StackTracePrinter delegate =
            StandardStackTracePrinter.rootLast().withFormatter(MessageFreeStackTraces::describe);

    @Override
    public void printStackTrace(Throwable throwable, Appendable out) throws IOException {
        delegate.printStackTrace(throwable, out);
    }

    private static String describe(Throwable failure) {
        var name = failure.getClass().getName();
        if (failure instanceof SQLException sql && sql.getSQLState() != null
                && SQLSTATE.matcher(sql.getSQLState()).matches()) {
            return name + " [SQLSTATE " + sql.getSQLState() + "]";
        }
        if (failure instanceof FileSystemException file && file.getFile() != null) {
            return name + " [" + file.getFile() + "]";
        }
        return name;
    }
}
