package io.github.piresrenan.orderhub.workforce.application.service;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import io.github.piresrenan.orderhub.users.application.port.in.ReadTenantMembershipStatusesUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.in.PurgeExpiredStaffLabelsUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.out.StaffProfileLabelRepository;
import io.github.piresrenan.orderhub.workforce.application.port.out.StaffProfileLabelRepository.LabelledProfile;
import io.github.piresrenan.orderhub.workforce.application.port.out.StaffProvisioningIntentRepository;
import io.github.piresrenan.orderhub.workforce.application.port.out.WorkforceTransactionExecutor;

/**
 * One run of the label purge of ADR-0027: a batch of expired invitations and a bounded sweep of the labelled
 * profiles whose membership is terminated. A termination executed by the previous version leaves such a label.
 *
 * <p>The sweep resumes where the previous run stopped and starts again after the last profile. The position is kept
 * in memory, so a restart starts again from the beginning.</p>
 */
public final class StaffLabelPurgeService implements PurgeExpiredStaffLabelsUseCase {

    private static final int INVITATION_BATCH = 100;
    private static final String TERMINATED = "TERMINATED";

    private final StaffProvisioningIntentRepository intents;
    private final StaffProfileLabelRepository profiles;
    private final ReadTenantMembershipStatusesUseCase memberships;
    private final WorkforceTransactionExecutor transactions;
    private final int pageSize;
    private final int pagesPerRun;
    private LabelledProfile position;

    /** Takes the owners of the labels, the Users statuses and the bounds of the sweep in one run. */
    public StaffLabelPurgeService(StaffProvisioningIntentRepository intents, StaffProfileLabelRepository profiles,
            ReadTenantMembershipStatusesUseCase memberships, WorkforceTransactionExecutor transactions,
            int pageSize, int pagesPerRun) {
        this.intents = Objects.requireNonNull(intents, "intents");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.memberships = Objects.requireNonNull(memberships, "memberships");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        if (pageSize < 1 || pagesPerRun < 1) {
            throw new IllegalArgumentException("The sweep bounds must be positive");
        }
        this.pageSize = pageSize;
        this.pagesPerRun = pagesPerRun;
    }

    /** Runs both parts even when one fails, and then reports the failure. */
    @Override
    public synchronized int purgeOneBatch() {
        int changed = 0;
        RuntimeException failure = null;
        try {
            changed += intents.eraseExpiredLabels(INVITATION_BATCH);
        } catch (RuntimeException invitations) {
            failure = invitations;
        }
        try {
            changed += sweepProfiles();
        } catch (RuntimeException sweep) {
            if (failure == null) {
                failure = sweep;
            } else {
                failure.addSuppressed(sweep);
            }
        }
        if (failure != null) {
            throw failure;
        }
        return changed;
    }

    private int sweepProfiles() {
        int changed = 0;
        for (int page = 0; page < pagesPerRun; page++) {
            var result = transactions.execute(this::sweepOnePage);
            changed += result.changed();
            // Moved only after the page committed; a page that failed is read again.
            position = result.next();
            if (position == null) {
                break;
            }
        }
        return changed;
    }

    /** No row lock: a terminated membership never becomes active again, so erasing after reading it is safe. */
    private Page sweepOnePage() {
        // One more than the page tells whether this is the last one.
        List<LabelledProfile> found = profiles.findAfter(position, pageSize + 1);
        var page = found.subList(0, Math.min(pageSize, found.size()));
        int changed = 0;
        var users = page.stream().collect(Collectors.groupingBy(LabelledProfile::tenantId,
                Collectors.mapping(LabelledProfile::userId, Collectors.toList())));
        for (var tenant : users.entrySet()) {
            var statuses = memberships.statuses(tenant.getKey(), tenant.getValue());
            var terminated = tenant.getValue().stream().filter(user -> TERMINATED.equals(statuses.get(user))).toList();
            if (!terminated.isEmpty()) {
                changed += profiles.erase(tenant.getKey(), terminated);
            }
        }
        return new Page(changed, found.size() > pageSize ? page.getLast() : null);
    }

    private record Page(int changed, LabelledProfile next) {
    }
}
