package io.github.piresrenan.orderhub.migration;

import javax.sql.DataSource;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Switches the schema guard on when Flyway is switched off (#68): an application that does not migrate must not
 * start against a schema that is behind it. Commands set {@code orderhub.schema.guard.enabled=false}.
 */
@Configuration(proxyBeanMethods = false)
class SchemaGuardConfiguration {

    private static final String[] DEFAULT_LOCATIONS = {"classpath:db/migration", "classpath:db/baseline"};

    @Bean
    SmartInitializingSingleton schemaVersionGuard(ObjectProvider<DataSource> dataSource, Environment environment) {
        return () -> {
            var migratesItself = environment.getProperty("spring.flyway.enabled", Boolean.class, true);
            var guardEnabled = environment.getProperty("orderhub.schema.guard.enabled", Boolean.class, true);
            var source = dataSource.getIfUnique();
            if (migratesItself || !guardEnabled || source == null) {
                return;
            }
            var locations = Binder.get(environment).bind("spring.flyway.locations", Bindable.of(String[].class))
                    .orElse(DEFAULT_LOCATIONS);
            SchemaVersionGuard.verify(source, locations);
        };
    }
}
