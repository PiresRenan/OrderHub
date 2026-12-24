package io.github.piresrenan.orderhub.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Why: a released database holds the checksums of V1 to V46, and a fresh one is built from B44, so a changed byte in
 * either breaks every existing installation (#68, OH-034).
 * Scenario: the SHA-256 digests listed in this test against the migration files on the classpath.
 * Covers: each of the 44 accepted versioned migrations (V1 to V46, V19 and V20 do not exist) and the B44 baseline,
 * and the absence of any other file at or below V46.
 * Prevents: an edit, a rename, a new file below V47 or the baseline moved into the versioned location. A change
 * after V46 is a new migration, and the rules of docs/operations/migrations.md apply to it.
 */
class FrozenMigrationBytesTest {

    private static final int FROZEN_THROUGH = 46;
    /** SHA-256 of the accepted bytes, LF as committed. Never edit a line: a change belongs in a new migration. */
    private static final List<Entry> ACCEPTED = List.of(
            new Entry("b33ea59e4bf0a50bc040553ae77714a16d6497b12dff6d785676b2f48415248f",
                    "db/migration/V1__create_orders_schema.sql"),
            new Entry("cd2922bf3fbc5e77e6f11f6680c7dc6bb437cffcca8eafec0929382984082476",
                    "db/migration/V2__create_tenants_schema.sql"),
            new Entry("4f7042c9d2e96d9c9fbfd661f20b80a311a8bab6d749acf5d6cb8c011557cc0e",
                    "db/migration/V3__create_users_schema.sql"),
            new Entry("5acae674b2cffaadc5cac0550ba8793c4825a0766376789b5c71e3d6c93ac9aa",
                    "db/migration/V4__enforce_membership_user_reference.sql"),
            new Entry("df79880d6fa76f5956613993c80b82619da271cdc08e17167d38b8d33192ba1f",
                    "db/migration/V5__create_external_identity_bindings.sql"),
            new Entry("8abcd0cb5196da1904bb906e913134e4e6ad987502eba70bab8a74b47288379a",
                    "db/migration/V6__create_catalog_schema.sql"),
            new Entry("95d0e2f43f084730045b86a569732f380a3c2cabe1d8da15513b6a99c2b6b171",
                    "db/migration/V7__create_inventory_schema.sql"),
            new Entry("d7e81ab05bc2b8247a44702bb10036f5da22400d63c88cbf3a1667b6f6aca606",
                    "db/migration/V8__rename_order_item_product_to_variant.sql"),
            new Entry("e86d9fce218f91ea206904383117cc7eec81165789675215676dbc9348396f86",
                    "db/migration/V9__complete_catalog_commercial_model.sql"),
            new Entry("7a5d209b6112d885c51a8d88da4f0dfd3e122b8d7b5b97ca4214691d78946ec8",
                    "db/migration/V10__serialize_category_hierarchy_mutations.sql"),
            new Entry("00540b5f644b96a4ec42c96e66597ec4d3d2630a8de03b595ae38caf770ea65c",
                    "db/migration/V11__create_order_request_idempotency.sql"),
            new Entry("905a2fc89644c891ad3594d82d6527279eca79f4c6f9dca583e17c3e38969d11",
                    "db/migration/V12__create_authorization_schema.sql"),
            new Entry("cefa34eee270e2e6da3668d8fa5b78f8418daae41303d764067f1b6925c31735",
                    "db/migration/V13__create_workforce_schema.sql"),
            new Entry("1115757f31d459004bf99842a9185b0ea19b52fe18e7a2c2aa9106d7eae6935d",
                    "db/migration/V14__enforce_workforce_reporting_integrity.sql"),
            new Entry("646de0f69345370b1a6805e6cd41d14ed8f03af46e26069fe24ea6356d52b25a",
                    "db/migration/V15__enforce_workforce_governance_integrity.sql"),
            new Entry("99140fbb4a05403cb53280428520f33031d9c36c644d40d767d899197fc7f688",
                    "db/migration/V16__create_workforce_audit_evidence.sql"),
            new Entry("f2a1c15411ad52ed093a105febfa35848ee60f6fc0d27143ca8276528580dfca",
                    "db/migration/V17__create_customers_schema.sql"),
            new Entry("9919d0a8657396535b4f46a1291802f1aa3e65dda23371287d0a7860cfffc951",
                    "db/migration/V18__register_customer_order_permissions.sql"),
            new Entry("43ec46641fb3dd770b7f18d1b8055180a725a2b05301970330e26a381f087be4",
                    "db/migration/V21__create_analytical_subject_pseudonyms.sql"),
            new Entry("7f0f4ad0ce908701238893ab5291ab151298377a5a4f139d9acf4df001be0646",
                    "db/migration/V22__create_analytical_workforce_authority_change_facts.sql"),
            new Entry("4b91a255be3415cc7cc76ac159bee69c31223eaf16a79417ca5ca72a1e3f73a9",
                    "db/migration/V23__create_event_publication_registry.sql"),
            new Entry("f858107f90d6449e12cf5da415994826b3be255340bc7a7017e79fc479ca756b",
                    "db/migration/V24__establish_tenant_operational_lifecycle.sql"),
            new Entry("4f096490fcddce01aa22b00d6bf51d700f30e02bb6c61cc83a57676ab46de4c2",
                    "db/migration/V25__create_organizations_schema.sql"),
            new Entry("dcc63d7e7f813aa2b1ef9f40ff8a95df44b91d383ef22ca08c44cd298c6048a2",
                    "db/migration/V26__create_organization_tenant_placements.sql"),
            new Entry("d27a844827238b77678afca7d8e66b02224eeae7d14a9eb6beb274d0eaada6aa",
                    "db/migration/V27__establish_administrative_authorization.sql"),
            new Entry("e80c162a6946970c5d017c5bbea23aca6f09521b6b539c23c637a2245b44194f",
                    "db/migration/V28__create_administrative_grant_audit_evidence.sql"),
            new Entry("dd6f3175101b0565c4bf94e813c96c0eb2ff1a854d9432339eacf01b78c88424",
                    "db/migration/V29__create_organization_administrative_audit_evidence.sql"),
            new Entry("320b8ad46c48e87d17d7d72fee984070c0b23063659c769c015b557bb8a8038c",
                    "db/migration/V30__create_tenant_administrative_audit_evidence.sql"),
            new Entry("e814f3dbf021b625e6febe26a238f6f5697a873cbaefd5266bc6d2d5dcba0b93",
                    "db/migration/V31__enforce_administrative_audit_lifecycle_destinations.sql"),
            new Entry("1597307a08ec1895f09d0680aaa3a79687a08e63211f606f08cd99a0b69f5add",
                    "db/migration/V32__enforce_permission_classification_presence.sql"),
            new Entry("27f6a15e516d2ebc0d90cb5635327113a9abc7b8b2b03984acd8a56b70ff3e66",
                    "db/migration/V33__establish_catalog_administration_evidence.sql"),
            new Entry("0b2ec38e02f9c8accbb60f0e805d198ac07ff54bf402e18f94155aaef6ed68a2",
                    "db/migration/V34__create_inventory_administration_evidence.sql"),
            new Entry("685eb24ff34a6ee5bf3a71adf3df56160c8a765e8b6e0a5475c687a093bf4553",
                    "db/migration/V35__govern_category_and_base_price_administration.sql"),
            new Entry("f3c2d1a14fa057d879490d473065beb27b8057daae7248ed60b53eced33c7fe4",
                    "db/migration/V36__establish_tenant_membership_lifecycle.sql"),
            new Entry("7a2238d5f51fb98b1acd42a3bd40320604bedb0e7ce437582733dafbe59ed07a",
                    "db/migration/V37__establish_staff_provisioning_intent.sql"),
            new Entry("8670568dd64a4579baac7e83e20bc67ea0781b6537043f2c4da011a30e44ae2c",
                    "db/migration/V38__establish_staff_provisioning_evidence.sql"),
            new Entry("d3f2d5c05eb828a901b76c3f3be4bf4f24461a1b8c98bb571c55fba0ac641c4b",
                    "db/migration/V39__stabilize_staff_provisioning_authority.sql"),
            new Entry("9a7f789dbbc1a32b70c007f233755743304719201a9d8ab11da16fbec427fa7d",
                    "db/migration/V40__enforce_staff_proof_expiry_after_lock_wait.sql"),
            new Entry("346cb95bea0f0b98c194ae8ffdb69d71a83c64f748a1a8b860cec9505c8e5a15",
                    "db/migration/V41__establish_customer_account_link_proofs.sql"),
            new Entry("ca2f46a7a17735ea034b04f6b8b12b21afd074c5d47f14b1cdb425d8586a635a",
                    "db/migration/V42__establish_external_identity_lifecycle.sql"),
            new Entry("76511c2b9bff9d4703744600877758d3903fec4b30d463fd6ecb53ac529d85e7",
                    "db/migration/V43__establish_tenant_membership_evidence.sql"),
            new Entry("ce759e198f1daeabc71b7fd8e4984f9320be607330e5d5872ff1f0cffacb45dd",
                    "db/migration/V44__bound_analytical_fact_retention.sql"),
            new Entry("6eb5a26e4eca702cec4e342694795b9f8b7e67e05f0cf164973c3d91967a4914",
                    "db/migration/V45__index_tenant_memberships_by_user_status.sql"),
            new Entry("8cbc2697c4e8a56438629fe54bd1bfc25924236269ee1c974dfc3b29faaca20e",
                    "db/migration/V46__establish_first_operator_bootstrap.sql"),
            new Entry("ad1b03dbbfd4b1d9ec3a04be4961dfa6a54aaf75bb36b19fd9d93b441f5c07a6",
                    "db/baseline/B44__orderhub_schema.sql"));

    private static final Pattern VERSIONED = Pattern.compile("V(\\d+)__.+\\.sql");

    @Test
    void everyAcceptedMigrationAndTheBaselineKeepTheirBytes() throws Exception {
        var entries = ACCEPTED;
        assertThat(entries).hasSize(45);
        for (var entry : entries) {
            var path = resource(entry.path());
            assertThat(sha256(Files.readAllBytes(path))).as("accepted bytes of %s", entry.path()).isEqualTo(entry.digest());
        }
    }

    @Test
    void noOtherVersionedMigrationExistsAtOrBelowTheFrozenVersion() throws Exception {
        var listed = ACCEPTED.stream().map(Entry::path).filter(path -> path.startsWith("db/migration/"))
                .map(path -> path.substring("db/migration/".length())).collect(Collectors.toCollection(TreeSet::new));
        var present = new TreeSet<String>();
        try (Stream<Path> files = Files.list(resource("db/migration"))) {
            files.map(file -> file.getFileName().toString()).forEach(name -> {
                var matcher = VERSIONED.matcher(name);
                if (matcher.matches() && Integer.parseInt(matcher.group(1)) <= FROZEN_THROUGH) {
                    present.add(name);
                }
            });
        }
        assertThat(present).isEqualTo(listed).hasSize(44);
    }

    @Test
    void theBaselineStaysOutsideTheVersionedLocation() throws Exception {
        assertThat(getClass().getClassLoader().getResource("db/migration/B44__orderhub_schema.sql")).isNull();
        assertThat(resource("db/baseline/B44__orderhub_schema.sql")).isRegularFile();
    }

    private Path resource(String name) {
        var url = getClass().getClassLoader().getResource(name);
        assertThat(url).as("classpath resource %s", name).isNotNull();
        try {
            return Path.of(url.toURI());
        } catch (java.net.URISyntaxException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String sha256(byte[] bytes) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private record Entry(String digest, String path) {
    }
}
