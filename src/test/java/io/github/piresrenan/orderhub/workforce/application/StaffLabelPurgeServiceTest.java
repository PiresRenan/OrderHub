package io.github.piresrenan.orderhub.workforce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import io.github.piresrenan.orderhub.users.application.port.in.ReadTenantMembershipStatusesUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.out.StaffProfileLabelRepository;
import io.github.piresrenan.orderhub.workforce.application.port.out.StaffProfileLabelRepository.LabelledProfile;
import io.github.piresrenan.orderhub.workforce.application.port.out.StaffProvisioningIntentRepository;
import io.github.piresrenan.orderhub.workforce.application.port.out.WorkforceTransactionExecutor;
import io.github.piresrenan.orderhub.workforce.application.service.StaffLabelPurgeService;

/**
 * Why: a failure in one part of the label purge must not leave personal data of the other part behind (ADR-0027).
 * Covers: failures of the invitation batch and of the profile sweep, the position after a failed page and a User
 * without a membership.
 * Prevents: a skipped page, a swallowed failure and an erasure without a known terminated membership.
 */
class StaffLabelPurgeServiceTest {

    private static final UUID TENANT = new UUID(0, 1);
    private static final LabelledProfile FIRST = new LabelledProfile(TENANT, new UUID(0, 1));
    private static final LabelledProfile SECOND = new LabelledProfile(TENANT, new UUID(0, 2));

    private final StaffProvisioningIntentRepository intents = mock(StaffProvisioningIntentRepository.class);
    private final StaffProfileLabelRepository profiles = mock(StaffProfileLabelRepository.class);
    private final ReadTenantMembershipStatusesUseCase memberships = mock(ReadTenantMembershipStatusesUseCase.class);
    private final StaffLabelPurgeService service = new StaffLabelPurgeService(intents, profiles, memberships,
            new WorkforceTransactionExecutor() {
                @Override
                public <T> T execute(Supplier<T> work) {
                    return work.get();
                }
            }, 1, 2);

    @Test
    void aFailedInvitationBatchStillSweepsAndIsReported() {
        var failure = new IllegalStateException("invitations");
        when(intents.eraseExpiredLabels(anyInt())).thenThrow(failure);
        when(profiles.findAfter(null, 2)).thenReturn(List.of(FIRST));
        when(memberships.statuses(TENANT, List.of(FIRST.userId()))).thenReturn(Map.of(FIRST.userId(), "TERMINATED"));

        assertThatThrownBy(service::purgeOneBatch).isSameAs(failure);
        verify(profiles).erase(TENANT, List.of(FIRST.userId()));
    }

    @Test
    void aFailedPageIsReadAgainAndTheInvitationBatchStillRuns() {
        var positions = new ArrayList<LabelledProfile>();
        var failure = new IllegalStateException("second page");
        when(profiles.findAfter(null, 2)).thenReturn(List.of(FIRST, SECOND));
        when(profiles.findAfter(FIRST, 2)).thenAnswer(call -> {
            positions.add(call.getArgument(0));
            throw failure;
        });
        when(memberships.statuses(TENANT, List.of(FIRST.userId()))).thenReturn(Map.of());

        assertThatThrownBy(service::purgeOneBatch).isSameAs(failure);
        assertThatThrownBy(service::purgeOneBatch).isSameAs(failure);
        assertThat(positions).containsExactly(FIRST, FIRST);
        verify(intents, org.mockito.Mockito.times(2)).eraseExpiredLabels(100);
        // A User without a membership erases nothing.
        verify(profiles, org.mockito.Mockito.never()).erase(TENANT, List.of(FIRST.userId()));
    }
}
