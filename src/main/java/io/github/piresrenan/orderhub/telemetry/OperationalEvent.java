package io.github.piresrenan.orderhub.telemetry;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/**
 * The closed list of events the application logs. An event carries its fixed code and, for a failure, the exception
 * classes and lines; it takes no free value, so no identifier or credential can enter it.
 */
public enum OperationalEvent {

    ACCESS_DENIED("access_denied", Level.WARN),
    AUTHENTICATION_UNAVAILABLE("authentication_unavailable", Level.WARN),
    TRANSIENT_FAILURE("transient_failure", Level.WARN),
    UNEXPECTED_FAILURE("unexpected_failure", Level.ERROR),
    PROJECTION_FAILED("projection_failed", Level.ERROR),
    CLEANUP_FAILED("cleanup_failed", Level.ERROR);

    private static final Logger LOG = LoggerFactory.getLogger(OperationalEvent.class);

    private final String code;
    private final Level level;

    OperationalEvent(String code, Level level) {
        this.code = code;
        this.level = level;
    }

    /** Logs this event. */
    public void record() {
        record(null);
    }

    /**
     * Logs this event with the failure that caused it.
     *
     * @param cause the failure, or {@code null}; its message is not written by the structured console
     */
    public void record(Throwable cause) {
        var event = LOG.atLevel(level).addKeyValue("event.code", code);
        if (cause != null) {
            event = event.setCause(cause);
        }
        event.log(code);
    }
}
