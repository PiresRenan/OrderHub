package io.github.piresrenan.orderhub.privacy.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.piresrenan.orderhub.analytics.application.port.in.erasure.EraseAnalyticalPseudonymsUseCase;
import io.github.piresrenan.orderhub.authorization.application.port.in.erasure.HoldsAdministrativeGrantUseCase;
import io.github.piresrenan.orderhub.privacy.adapter.out.transaction.SpringErasureTransaction;
import io.github.piresrenan.orderhub.privacy.application.port.in.ErasePersonUseCase;
import io.github.piresrenan.orderhub.privacy.application.service.ErasePersonService;
import io.github.piresrenan.orderhub.users.application.port.in.erasure.EraseUserIdentityUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.in.erasure.EraseStaffPersonDataUseCase;

/** Composition of the erasure of a person. */
@Configuration(proxyBeanMethods = false)
public class PrivacyConfiguration {

    /** One transaction over the ports of the owners. */
    @Bean
    ErasePersonUseCase erasePersonUseCase(EraseUserIdentityUseCase identities, HoldsAdministrativeGrantUseCase grants,
            EraseStaffPersonDataUseCase staff, EraseAnalyticalPseudonymsUseCase pseudonyms,
            PlatformTransactionManager manager) {
        var template = new TransactionTemplate(manager);
        template.setTimeout(15);
        return new ErasePersonService(identities, grants, staff, pseudonyms, new SpringErasureTransaction(template));
    }
}
