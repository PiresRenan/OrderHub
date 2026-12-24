package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The closed list of issuer algorithms. */
class TokenAlgorithmTest {

    @Test
    void acceptsExactlyTheTwoNamesInAnyOrder() {
        // Why: the closed list is the whole algorithm policy.
        // Covers: each name alone and both in either order.
        // Prevents: a list that rejects a supported name.
        assertThat(TokenAlgorithm.requireClosedList(List.of("RS256"))).containsExactly(TokenAlgorithm.RS256);
        assertThat(TokenAlgorithm.requireClosedList(List.of("ML-DSA-87"))).containsExactly(TokenAlgorithm.ML_DSA_87);
        assertThat(TokenAlgorithm.requireClosedList(List.of("ML-DSA-87", "RS256")))
                .containsExactly(TokenAlgorithm.ML_DSA_87, TokenAlgorithm.RS256);
        assertThat(TokenAlgorithm.requireClosedList(List.of("RS256", "ML-DSA-87")))
                .containsExactly(TokenAlgorithm.RS256, TokenAlgorithm.ML_DSA_87);
    }

    @Test
    void refusesMissingEmptyUnknownAndRepeated() {
        // Why: every deviation from the list must stop start-up, not be corrected silently.
        // Covers: null, empty, unknown algorithms (including none and HMAC), case and space variants, a null entry and repeats.
        // Prevents: a lenient parser that widens the trust the operator declared.
        assertThatThrownBy(() -> TokenAlgorithm.requireClosedList(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TokenAlgorithm.requireClosedList(List.of())).isInstanceOf(IllegalArgumentException.class);
        for (var bad : new String[] {"none", "HS256", "ES256", "RS384", "PS256", "EdDSA", "ML-DSA-65", "ML-DSA-44",
                "rs256", "ml-dsa-87", " RS256", "RS256 ", "ML_DSA_87", ""}) {
            assertThatThrownBy(() -> TokenAlgorithm.requireClosedList(List.of(bad)))
                    .as(bad).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> TokenAlgorithm.requireClosedList(List.of("RS256", bad)))
                    .as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> TokenAlgorithm.requireClosedList(Arrays.asList("RS256", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TokenAlgorithm.requireClosedList(List.of("RS256", "RS256")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TokenAlgorithm.requireClosedList(List.of("ML-DSA-87", "RS256", "ML-DSA-87")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theErrorNamesAHarmlessAlgorithmAndMasksAnythingElse() {
        // Why: configuration errors reach logs; hostile or oversized text must not.
        // Covers: a plain unknown name and a long name with control characters.
        // Prevents: log injection through a bad value.
        assertThatThrownBy(() -> TokenAlgorithm.requireClosedList(List.of("HS256"))).hasMessageContaining("HS256");
        assertThatThrownBy(() -> TokenAlgorithm.requireClosedList(List.of("x".repeat(100) + "\nINJECTED")))
                .hasMessageNotContaining("INJECTED");
    }
}
