package io.github.piresrenan.orderhub.security.transport;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.apache.catalina.Lifecycle;
import org.apache.catalina.LifecycleListener;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.tomcat.ConfigurableTomcatWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/**
 * Refuses to start the retained deployment outside the transport profile (see {@link TlsProfileGuard}).
 *
 * <p>The check of the JVM and of the database URL runs when the web server is created, before the data source
 * connects and before any port is bound. The check of the listener runs twice: when its connector is initialised,
 * before it binds, on the protocols and cipher suites the bundle gave it, and once it has started, on the
 * protocols and cipher suites Tomcat resolved against the JVM and will really offer.
 * {@code orderhub.security.tls.allowed-groups} widens only the key exchange groups.</p>
 */
@Configuration(proxyBeanMethods = false)
@Profile("retained")
class TlsProfileConfiguration {

    @Bean
    WebServerFactoryCustomizer<ConfigurableTomcatWebServerFactory> transportProfileGuard(Environment environment,
            ObjectProvider<JdbcConnectionDetails> database) {
        return factory -> {
            var allowedGroups = allowedGroups(environment);
            var details = database.getIfAvailable();
            var url = details == null ? environment.getProperty("spring.datasource.url") : details.getJdbcUrl();
            var jvm = jvm();
            TlsProfileGuard.require(jvm, List.of(), allowedGroups, url);
            factory.addConnectorCustomizers(connector -> connector.addLifecycleListener(
                    listener(connector, jvm, allowedGroups, url)));
        };
    }

    /** The groups allowed in addition to the profile, from a comma separated value or an indexed list. */
    static List<String> allowedGroups(Environment environment) {
        return Binder.get(environment)
                .bind("orderhub.security.tls.allowed-groups", Bindable.listOf(String.class))
                .orElse(List.of());
    }

    private static LifecycleListener listener(org.apache.catalina.connector.Connector connector,
            TlsProfileGuard.Jvm jvm, List<String> allowedGroups, String url) {
        return event -> {
            var type = event.getType();
            if (Lifecycle.AFTER_INIT_EVENT.equals(type)) {
                // Before the connector binds: what the bundle made of the listener configuration.
                var configured = new ArrayList<TlsProfileGuard.Connector>();
                for (var host : connector.getProtocolHandler().findSslHostConfigs()) {
                    configured.add(new TlsProfileGuard.Connector(host.getHostName(),
                            List.copyOf(host.getProtocols()), List.copyOf(host.getJsseCipherNames())));
                }
                TlsProfileGuard.require(jvm, withAtLeastOne(configured), allowedGroups, url);
            } else if (Lifecycle.AFTER_START_EVENT.equals(type)) {
                // Once started: what Tomcat resolved against the JVM and will really offer.
                var enabled = new ArrayList<TlsProfileGuard.Connector>();
                for (var host : connector.getProtocolHandler().findSslHostConfigs()) {
                    enabled.add(new TlsProfileGuard.Connector(host.getHostName(),
                            asList(host.getEnabledProtocols()), asList(host.getEnabledCiphers())));
                }
                TlsProfileGuard.require(jvm, withAtLeastOne(enabled), allowedGroups, url);
            }
        };
    }

    /** A listener without any TLS host configuration is not a listener that can be confirmed. */
    private static List<TlsProfileGuard.Connector> withAtLeastOne(List<TlsProfileGuard.Connector> listeners) {
        return listeners.isEmpty() ? List.of(new TlsProfileGuard.Connector("none", List.of(), List.of())) : listeners;
    }

    private static TlsProfileGuard.Jvm jvm() {
        try {
            return TlsProfileGuard.Jvm.effective();
        } catch (Exception exception) {
            throw new IllegalStateException("The TLS settings of the JVM cannot be read, so the transport profile "
                    + "cannot be confirmed.", exception);
        }
    }

    private static List<String> asList(String[] values) {
        return values == null ? List.of() : Arrays.asList(values);
    }
}
