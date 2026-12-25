package io.github.piresrenan.orderhub.telemetry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;

import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.boot.diagnostics.FailureAnalyzer;

/**
 * Says why the application refuses to start. The structured log carries no exception message, so without this the
 * reason of a refusal would be lost. Only the text of exceptions that this service creates is repeated: it names
 * settings, files and expected values. The text of a library may quote a value, so it stays out of the log.
 */
class StartupRefusalAnalyzer implements FailureAnalyzer {

    private static final String SERVICE_PACKAGE = "io.github.piresrenan.orderhub.";

    private static final String ACTION =
            "Correct the setting named above and start again. docs/operations/configuration.md lists every setting.";

    @Override
    public FailureAnalysis analyze(Throwable failure) {
        var reasons = new ArrayList<String>();
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (var cause = failure; cause != null && seen.add(cause); cause = cause.getCause()) {
            var trace = cause.getStackTrace();
            if (trace.length > 0 && trace[0].getClassName().startsWith(SERVICE_PACKAGE) && hasOwnText(cause)) {
                reasons.add(cause.getMessage() + " (" + trace[0].getClassName() + ":" + trace[0].getLineNumber()
                        + ")");
            }
        }
        return reasons.isEmpty()
                ? null : new FailureAnalysis(String.join(System.lineSeparator(), reasons), ACTION, failure);
    }

    /** An exception built from a cause alone takes the text of that cause, which is not ours to repeat. */
    private static boolean hasOwnText(Throwable exception) {
        var message = exception.getMessage();
        var cause = exception.getCause();
        return message != null && !message.isBlank() && (cause == null || !message.equals(cause.toString()));
    }
}
