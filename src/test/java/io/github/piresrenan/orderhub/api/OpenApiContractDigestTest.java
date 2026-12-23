package io.github.piresrenan.orderhub.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;

/** Why: the digest travels with the document; Covers: its resource and format; Prevents: starting without it. */
class OpenApiContractDigestTest {

    private static final String DIGEST = "sha384:" + "ab".repeat(48);

    private static ByteArrayResource resource(String text) {
        return new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void putsTheDigestFromTheResourceIntoInfo() {

        var api = new OpenAPI().info(new Info().title("t").version("1"));

        new OpenApiConfiguration().contractDigest(resource(DIGEST + "\n")).customise(api);

        assertThat(api.getInfo().getExtensions()).containsEntry("x-contract-digest", DIGEST);
    }

    @Test
    void theShippedResourceHasTheDigestFormat() {

        assertThat(new ClassPathResource("contract/openapi.digest").exists()).isTrue();
        assertThat(OpenApiConfiguration.readContractDigest(new ClassPathResource("contract/openapi.digest")))
                .matches("sha384:[0-9a-f]{96}");
    }

    @Test
    void refusesAMissingResource() {

        assertThatThrownBy(() -> new OpenApiConfiguration()
                .contractDigest(new ClassPathResource("contract/does-not-exist.digest")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("contract/openapi.digest");
    }

    @Test
    void refusesOtherFormats() {

        for (var text : new String[] {
                "", "\n", DIGEST, DIGEST + "\n\n", DIGEST + "\nextra\n", "sha256:" + "ab".repeat(32) + "\n",
                "sha384:" + "AB".repeat(48) + "\n", "sha384:" + "ab".repeat(47) + "\n", " " + DIGEST + "\n"}) {
            assertThatThrownBy(() -> new OpenApiConfiguration().contractDigest(resource(text)))
                    .as("rejects %s", text.replace("\n", "\\n"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("contract/openapi.digest");
        }
    }
}
