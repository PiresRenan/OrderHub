package io.github.piresrenan.orderhub.security.transport;

import java.io.IOException;
import java.security.KeyStoreException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.apache.catalina.Lifecycle;
import org.apache.catalina.LifecycleListener;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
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
 * before it binds, on the protocols, cipher suites and certificate the bundle gave it, and once it has started, on the
 * protocols and cipher suites Tomcat resolved against the JVM and will really offer.</p>
 *
 * <p>A command that runs this context without a web server opens no listener, but it connects to the database: the
 * JVM and the URL are checked before any bean is created.</p>
 */
@Configuration(proxyBeanMethods = false)
@Profile("retained")
class TlsProfileConfiguration {

    @Bean
    WebServerFactoryCustomizer<ConfigurableTomcatWebServerFactory> transportProfileGuard(Environment environment,
            ObjectProvider<JdbcConnectionDetails> database) {
        return factory -> {
            var details = database.getIfAvailable();
            var url = details == null ? environment.getProperty("spring.datasource.url") : details.getJdbcUrl();
            var jvm = jvm();
            TlsProfileGuard.require(jvm, List.of(), url);
            factory.addConnectorCustomizers(connector -> connector.addLifecycleListener(listener(connector, jvm, url)));
        };
    }

    @Bean
    @ConditionalOnNotWebApplication
    static BeanFactoryPostProcessor transportProfileGuardWithoutListener(Environment environment) {
        return beanFactory -> TlsProfileGuard.requireWithoutListener(environment);
    }

    private static LifecycleListener listener(org.apache.catalina.connector.Connector connector,
            TlsProfileGuard.Jvm jvm, String url) {
        return event -> {
            var type = event.getType();
            if (Lifecycle.AFTER_INIT_EVENT.equals(type)) {
                // Before the connector binds: what the bundle made of the listener configuration.
                var configured = new ArrayList<TlsProfileGuard.Connector>();
                for (var host : connector.getProtocolHandler().findSslHostConfigs()) {
                    configured.add(new TlsProfileGuard.Connector(host.getHostName(),
                            List.copyOf(host.getProtocols()), List.copyOf(host.getJsseCipherNames()),
                            certificateKeys(host)));
                }
                TlsProfileGuard.require(jvm, withAtLeastOne(configured), url);
            } else if (Lifecycle.AFTER_START_EVENT.equals(type)) {
                // Once started: what Tomcat resolved against the JVM and will really offer.
                var enabled = new ArrayList<TlsProfileGuard.Connector>();
                for (var host : connector.getProtocolHandler().findSslHostConfigs()) {
                    enabled.add(new TlsProfileGuard.Connector(host.getHostName(),
                            asList(host.getEnabledProtocols()), asList(host.getEnabledCiphers()),
                            certificateKeys(host)));
                }
                TlsProfileGuard.require(jvm, withAtLeastOne(enabled), url);
            }
        };
    }

    /** A listener without any TLS host configuration is not a listener that can be confirmed. */
    private static List<TlsProfileGuard.Connector> withAtLeastOne(List<TlsProfileGuard.Connector> listeners) {
        return listeners.isEmpty()
                ? List.of(new TlsProfileGuard.Connector("none", List.of(), List.of(), List.of())) : listeners;
    }

    /** The kind of key of every certificate the listener shows; one that cannot be read cannot be confirmed. */
    private static List<String> certificateKeys(SSLHostConfig host) {
        var keys = new ArrayList<String>();
        try {
            for (var configured : host.getCertificates()) {
                var store = configured.getCertificateKeystore();
                for (var alias : Collections.list(store.aliases())) {
                    if (store.isKeyEntry(alias)) {
                        keys.add(TlsProfileGuard.keyOf(store.getCertificate(alias).getPublicKey()));
                    }
                }
            }
        } catch (IOException | KeyStoreException unreadable) {
            throw new IllegalStateException("The certificate of the listener cannot be read, so the transport profile "
                    + "cannot be confirmed.", unreadable);
        }
        return keys;
    }

    /** The settings of the running JVM; a JVM that cannot tell them cannot be confirmed. */
    static TlsProfileGuard.Jvm jvm() {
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
