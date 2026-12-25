package io.github.piresrenan.orderhub.workforce.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import io.github.piresrenan.orderhub.workforce.application.model.IssueStaffProvisioningIntentCommand;
import io.github.piresrenan.orderhub.workforce.application.model.NewStaffProvisioningIntent;
import io.github.piresrenan.orderhub.workforce.application.model.StaffProvisioningIntentCreation;
import io.github.piresrenan.orderhub.workforce.application.port.out.StaffProvisioningIntentRepository;
import io.github.piresrenan.orderhub.workforce.application.service.StaffProvisioningIssuanceService;

/**
 * Why: a replay of an operation issued before the Staff label existed must still be recognized (ADR-0027).
 * Covers: fixed fingerprint vectors, computed outside this code, without and with a label.
 * Prevents: a changed encoding turning every retry of an earlier operation into a conflict.
 */
class StaffProvisioningFingerprintVectorTest {

    @Test
    void withoutALabelTheFingerprintIsTheEarlierOneByteForByte() {
        assertThat(fingerprint(new IssueStaffProvisioningIntentCommand(id(1), id(2), id(3), id(4), "CATALOG_MANAGER",
                id(5), id(6)))).isEqualTo("77d04a4c49097d47fadf341f00545f72701ec95ad394971d1d4b8d27b54f0268"
                        + "ff58b2c3e3cf9acb3c1bd1ed81fa9dd4");
    }

    @Test
    void withALabelTheFingerprintUsesTheSecondDomainAndIncludesTheLabel() {
        assertThat(fingerprint(new IssueStaffProvisioningIntentCommand(id(1), id(2), id(3), id(4), "CATALOG_MANAGER",
                id(5), id(6), "Ana Ara\u00FAjo"))).isEqualTo("1f5e8335235eb6ca9339a2440f4f86e8fa855769d7cc5110a4f7f109ee105de8"
                        + "c95be42de032a190b51b5ea67ce07b55");
    }

    private static String fingerprint(IssueStaffProvisioningIntentCommand command) {
        var repository = org.mockito.Mockito.mock(StaffProvisioningIntentRepository.class);
        var captured = ArgumentCaptor.forClass(NewStaffProvisioningIntent.class);
        org.mockito.Mockito.when(repository.create(captured.capture()))
                .thenReturn(new StaffProvisioningIntentCreation.Replay(id(7)));
        new StaffProvisioningIssuanceService(repository, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), Duration.ofMinutes(5),
                new SecureRandom()).issue(command);
        return HexFormat.of().formatHex(captured.getValue().requestFingerprint());
    }

    private static UUID id(int last) {
        return UUID.fromString("00000000-0000-4000-8000-00000000000" + last);
    }
}
