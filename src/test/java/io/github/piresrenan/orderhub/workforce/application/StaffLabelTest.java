package io.github.piresrenan.orderhub.workforce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.github.piresrenan.orderhub.workforce.application.model.StaffLabel;
import io.github.piresrenan.orderhub.workforce.application.port.in.ReadTenantWorkforceUseCase.TenantStaffMember;
import io.github.piresrenan.orderhub.workforce.application.port.out.TenantWorkforceReadRepository.IntentRow;
import io.github.piresrenan.orderhub.workforce.application.port.out.TenantWorkforceReadRepository.StaffRow;

/**
 * Why: the Staff label is personal data and the application holds the positive rule for it (ADR-0027).
 * Covers: accepted scripts, refusals the database does not repeat, and the text of the rows that carry it.
 * Prevents: a symbol or an unusual space being accepted, and a label reaching a log through a record.
 */
class StaffLabelTest {

    @Test
    void namesOfSeveralScriptsAreAccepted() {
        for (var label : new String[] {"Ana Ara\u00FAjo", "\u092A\u094D\u0930\u093F\u092F\u093E", "\u0645\u062D\u0645\u062F"}) {
            assertThat(StaffLabel.requireValid(label)).isEqualTo(label);
        }
    }

    @Test
    void anythingButLettersMarksDigitsAndTheListedPunctuationIsRefused() {
        for (var label : new String[] {"Ana\u00A0Silva", "Ana\u3000Silva", "Ana_Silva", "Ana \u20AC", "Ana \uD83D\uDE00"}) {
            assertThatThrownBy(() -> StaffLabel.requireValid(label)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Staff label is not acceptable");
        }
    }

    @Test
    void anAtSignIsRefused() {
        assertThatThrownBy(() -> StaffLabel.requireValid("Ana@Silva")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anAngleBracketIsRefused() {
        assertThatThrownBy(() -> StaffLabel.requireValid("Ana<Silva")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aTextDirectionCharacterIsRefused() {
        assertThatThrownBy(() -> StaffLabel.requireValid("Ana\u202Eavlis")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theRowsThatCarryTheLabelDoNotPrintIt() {
        var id = UUID.randomUUID();
        assertThat(new StaffRow(id, id, "ACTIVE", Instant.EPOCH, id, "d", id, "p", "OPERATIONAL", "Zyxsentinel").toString())
                .doesNotContain("Zyxsentinel");
        assertThat(new IntentRow(id, "ISSUED", id, id, id, null, id, Instant.EPOCH, Instant.EPOCH, true, "Zyxsentinel")
                .toString()).doesNotContain("Zyxsentinel");
        var member = new TenantStaffMember(id, id, "ACTIVE", "ACTIVE", id, "d", id, "p", "OPERATIONAL",
                List.of("AUDITOR"), Instant.EPOCH, "Zyxsentinel");
        assertThat(member.toString()).doesNotContain("Zyxsentinel", "AUDITOR");
    }
}
