package io.github.piresrenan.orderhub.telemetry;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.FileSystemException;
import java.sql.SQLException;
import java.util.regex.Pattern;

import org.springframework.boot.logging.StackTracePrinter;
import org.springframework.boot.logging.StandardStackTracePrinter;

/**
 * Stack traces of the structured console: exception classes and lines, never messages. A database message may carry
 * the values of a row. Two facts that identify a failure without quoting data follow the class: the SQLSTATE of a
 * database failure and the path of a file that cannot be read. The JDK writes the message of its own
 * {@link FileNotFoundException} from the path and the reason of the system, so that class alone keeps its message,
 * unless it holds a URL: an HTTP client reports a missing resource with the same class.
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
        // Not the subclasses: their message is written by whoever declared them.
        if (failure.getClass() == FileNotFoundException.class && failure.getMessage() != null
                && !failure.getMessage().contains("://")) {
            return name + " [" + failure.getMessage() + "]";
        }
        return name;
    }
}
