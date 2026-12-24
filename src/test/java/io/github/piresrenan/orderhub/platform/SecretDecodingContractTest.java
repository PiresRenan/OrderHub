package io.github.piresrenan.orderhub.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.objenesis.ObjenesisStd;

import io.github.piresrenan.orderhub.customers.application.port.in.linking.CustomerLinkUnavailableException;
import io.github.piresrenan.orderhub.customers.application.service.CustomerAccountLinkingService;
import io.github.piresrenan.orderhub.users.application.port.in.ExternalIdentityLifecycleUnavailableException;
import io.github.piresrenan.orderhub.users.application.service.ExternalIdentityLifecycleService;
import io.github.piresrenan.orderhub.workforce.application.service.StaffProvisioningConsumptionService;
import io.github.piresrenan.orderhub.workforce.application.service.StaffProvisioningUnavailableException;

/**
 * Why: three modules each read a one-time secret the same way, on purpose, so none depends on another.
 * Covers: the same accepted and refused encodings, and the same SHA-384 digest, in all three readers.
 * Prevents: the copies drifting apart, so one module accepts a second spelling of a secret that another refuses.
 */
class SecretDecodingContractTest {

    private static final byte[] SECRET = new byte[32];

    static {
        for (var index = 0; index < SECRET.length; index++) {
            SECRET[index] = (byte) (index * 7 + 1);
        }
    }

    /** One module's reader: how to call it and which exception it raises for a refused secret. */
    private record Reader(String module, String method, Class<?> owner, boolean isStatic,
            Class<? extends RuntimeException> refusal) {

        byte[] read(String secret) throws Exception {
            Method method = owner.getDeclaredMethod(this.method, String.class);
            method.setAccessible(true);
            var target = isStatic ? null : new ObjenesisStd().newInstance(owner);
            try {
                return (byte[]) method.invoke(target, secret);
            } catch (InvocationTargetException failure) {
                if (failure.getCause() instanceof Exception cause) {
                    throw cause;
                }
                throw failure;
            }
        }

        @Override
        public String toString() {
            return module;
        }
    }

    static Stream<Reader> readers() {
        return Stream.of(
                new Reader("customers", "decodeDigest", CustomerAccountLinkingService.class, true,
                        CustomerLinkUnavailableException.class),
                new Reader("users", "decodeDigest", ExternalIdentityLifecycleService.class, true,
                        ExternalIdentityLifecycleUnavailableException.class),
                new Reader("workforce", "digest", StaffProvisioningConsumptionService.class, false,
                        StaffProvisioningUnavailableException.class));
    }

    private static String canonical() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(SECRET);
    }

    @ParameterizedTest
    @MethodSource("readers")
    void aCanonicalSecretIsHashedWithSha384(Reader reader) throws Exception {
        assertThat(canonical()).hasSize(43);

        assertThat(reader.read(canonical())).isEqualTo(MessageDigest.getInstance("SHA-384").digest(SECRET));
    }

    @ParameterizedTest
    @MethodSource("readers")
    void everyOtherSpellingIsRefused(Reader reader) {
        var valid = canonical();
        // The last character of 43 characters carries only 4 bits of 6, so another character there decodes to the
        // same bytes but is not the canonical spelling.
        var lastIndex = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".indexOf(valid.charAt(42));
        var other = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".charAt((lastIndex + 1) % 64);
        var spellings = List.of(valid.substring(0, 42), valid + "A", valid + "=", valid.substring(0, 42) + other,
                valid.substring(0, 20) + "+" + valid.substring(21), valid.substring(0, 20) + "/" + valid.substring(21),
                valid.substring(0, 20) + " " + valid.substring(21), "", "A".repeat(44));

        for (var spelling : spellings) {
            assertThatThrownBy(() -> reader.read(spelling)).as("%s: '%s'", reader.module(), spelling)
                    .isInstanceOf(reader.refusal());
        }
        assertThatThrownBy(() -> reader.read(null)).isInstanceOf(reader.refusal());
    }

    @Test
    void theThreeReadersAreCovered() {
        assertThat(readers().map(Reader::module)).containsExactly("customers", "users", "workforce");
    }
}
