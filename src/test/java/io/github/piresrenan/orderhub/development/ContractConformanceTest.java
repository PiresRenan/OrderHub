package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Why: every end-to-end suite trusts this check, so a difference it does not see passes everywhere.
 * Covers: synthetic responses against a small contract: the correct ones, and one for each kind of difference.
 * Prevents: a difference accepted in silence, a correct response refused, and a value copied into a message.
 */
class ContractConformanceTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CONTRACT = """
            {
              "paths": {
                "/things/{id}": {
                  "get": {"operationId": "thingsView", "responses": {
                    "200": {"content": {"application/json": {"schema": {"$ref": "#/components/schemas/Thing"}}}},
                    "404": {"content": {"application/problem+json": {"schema": {"type": "object"}}}}
                  }},
                  "delete": {"operationId": "thingsDelete", "responses": {"204": {"description": "Deleted."}}}
                },
                "/things/sizes": {
                  "get": {"operationId": "thingsSizes", "responses": {
                    "200": {"content": {"application/json": {
                      "schema": {"type": "array", "items": {"type": "integer"}}}}}
                  }}
                },
                "/proofs": {
                  "post": {"operationId": "proofsIssue", "responses": {
                    "200": {"content": {"application/json": {"schema": {"oneOf": [
                      {"$ref": "#/components/schemas/Issued"}, {"$ref": "#/components/schemas/Replay"}]}}}},
                    "201": {"content": {"application/json": {"schema": {"oneOf": [
                      {"$ref": "#/components/schemas/Replay"}, {"$ref": "#/components/schemas/Replay"}]}}}},
                    "202": {"content": {"application/json": {"schema": {"anyOf": [{"type": "string"}]}}}},
                    "203": {"content": {"application/json": {"schema": {"$ref": "#/components/schemas/Absent"}}}},
                    "206": {"content": {"application/json": {"schema": {
                      "required": ["name"], "properties": {"name": {"type": "string"}}}}}},
                    "207": {"content": {"application/json": {"schema": {"oneOf": [
                      {"$ref": "#/components/schemas/Replay"}, {"$ref": "#/components/schemas/Absent"}]}}}},
                    "208": {"content": {"application/json": {"schema": {"oneOf": [
                      {"$ref": "#/components/schemas/Replay"}, {"anyOf": [{"type": "string"}]}]}}}}
                  }}
                }
              },
              "components": {"schemas": {
                "Thing": {
                  "type": "object",
                  "required": ["id", "createdAt", "label", "kind", "parts"],
                  "properties": {
                    "id": {"type": "string", "format": "uuid"},
                    "createdAt": {"type": "string", "format": "date-time"},
                    "label": {"type": ["string", "null"]},
                    "size": {"type": "integer"},
                    "state": {"type": "string", "enum": ["OPEN", "CLOSED"]},
                    "kind": {"type": "string", "const": "THING"},
                    "parts": {"type": "array", "items": {"$ref": "#/components/schemas/Part"}}
                  }
                },
                "Part": {"type": "object", "required": ["name"], "properties": {"name": {"type": "string"}}},
                "Issued": {"type": "object", "required": ["proof", "credential"],
                  "properties": {"proof": {"type": "string"}, "credential": {"type": "string"}}},
                "Replay": {"type": "object", "required": ["proof"], "properties": {"proof": {"type": "string"}}}
              }}
            }
            """;
    private static final String THING = """
            {"id": "02100000-0000-4000-8000-000000000001", "createdAt": "2026-12-30T10:00:00.123456Z", "label": null,
             "size": 3, "state": "OPEN", "kind": "THING", "parts": [{"name": "a"}, {"name": "b"}]}
            """;
    private static final String VIEW = "thingsView (GET /things/{id}) 200: ";

    private final ContractConformance contract = new ContractConformance(JSON.readTree(CONTRACT));

    private List<String> view(String body) {
        return contract.problems("GET", "/things/1", 200, "application/json", body);
    }

    private List<String> issue(int status, String body) {
        return contract.problems("POST", "/proofs", status, "application/json", body);
    }

    /** The correct body with one field replaced, or added when the contract does not have it. */
    private static String thingWith(String field, String value) {
        var thing = (ObjectNode) JSON.readTree(THING);
        thing.set(field, JSON.readTree(value));
        return thing.toString();
    }

    @Test
    void aCorrectResponseIsAccepted() {
        assertThat(view(THING)).isEmpty();
        assertThat(view(thingWith("label", "\"text\""))).isEmpty();
        assertThat(view(thingWith("createdAt", "\"2026-12-30T07:00:00-03:00\""))).isEmpty();
        assertThat(contract.problems("GET", "/things/1", 200, "Application/JSON; charset=UTF-8", THING)).isEmpty();
        assertThat(contract.problems("GET", "/things/1", 404, "application/problem+json", "{}")).isEmpty();
        assertThat(contract.problems("DELETE", "/things/1", 204, "", "")).isEmpty();
        // The literal route wins over the template that also fits it.
        assertThat(contract.problems("GET", "/things/sizes", 200, "application/json", "[1, 2]")).isEmpty();
        assertThat(issue(200, "{\"proof\": \"p\", \"credential\": \"c\"}")).isEmpty();
        assertThat(issue(200, "{\"proof\": \"p\"}")).isEmpty();
    }

    @Test
    void aRouteOutsideTheContractIsIgnored() {
        for (var path : List.of("/other", "/things", "/things/", "/things/1/parts")) {
            assertThat(contract.problems("GET", path, 500, "text/html", "<p>")).as(path).isEmpty();
        }
        assertThat(contract.problems("PATCH", "/things/1", 405, "text/html", "<p>")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '\'', textBlock = """
            size      | null                         | is null, declared as "integer"
            size      | "canary"                     | is string, declared as "integer"
            size      | 1.5                          | is number, declared as "integer"
            label     | 7                            | is number, declared as ["string","null"]
            parts     | {}                           | is object, declared as "array"
            state     | "canary"                     | is not one of the declared values
            kind      | "canary"                     | is not the declared constant
            extra     | "canary"                     | is not declared
            extra     | null                         | is not declared
            id        | "canary"                     | does not have the format uuid
            id        | "1-1-1-1-1"                  | does not have the format uuid
            createdAt | "canary"                     | does not have the format date-time
            createdAt | "2026-12-30T10:00:00"        | does not have the format date-time
            createdAt | "2026-02-30T10:00:00Z"       | does not have the format date-time
            """)
    void aFieldThatDiffersIsNamedAndItsValueIsNot(String field, String value, String problem) {
        // The whole message is compared, so a value inside it would be seen.
        assertThat(view(thingWith(field, value))).containsExactly(VIEW + "$." + field + ": " + problem);
    }

    @Test
    void aRequiredFieldThatIsAbsentIsRefused() {
        var thing = (ObjectNode) JSON.readTree(THING);
        thing.remove("label");

        assertThat(view(thing.toString())).containsExactly(VIEW + "$.label: is required and absent");
    }

    @Test
    void everyDifferenceIsListedWithItsPathAlsoInsideAList() {
        var problems = view(thingWith("parts", "[{\"name\": \"a\"}, {\"name\": null}, {\"other\": 1}]")
                .replace("\"size\":3", "\"size\":true"));

        assertThat(problems).containsExactly(
                VIEW + "$.size: is boolean, declared as \"integer\"",
                VIEW + "$.parts[1].name: is null, declared as \"string\"",
                VIEW + "$.parts[2].name: is required and absent",
                VIEW + "$.parts[2].other: is not declared");
    }

    @Test
    void aBodyFitsExactlyOneAlternative() {
        assertThat(issue(200, "{\"credential\": \"canary\"}"))
                .containsExactly("proofsIssue (POST /proofs) 200: $: fits 0 alternatives of oneOf, not exactly one");
        assertThat(issue(201, "{\"proof\": \"canary\"}"))
                .containsExactly("proofsIssue (POST /proofs) 201: $: fits 2 alternatives of oneOf, not exactly one");
    }

    @Test
    void aStatusMediaTypeOrBodyThatIsNotDeclaredIsRefused() {
        assertThat(contract.problems("GET", "/things/1", 413, "application/problem+json", "{}"))
                .containsExactly("thingsView (GET /things/{id}) 413: the status is not declared");
        for (var type : List.of("text/html", "application/problem+json", "")) {
            assertThat(contract.problems("GET", "/things/1", 200, type, THING)).as(type)
                    .containsExactly(VIEW + "the media type is not declared");
        }
        assertThat(contract.problems("DELETE", "/things/1", 204, "", "canary")).containsExactly(
                "thingsDelete (DELETE /things/{id}) 204: the response has a body and none is declared");
        assertThat(view("")).containsExactly(VIEW + "the declared body is absent");
        assertThat(view("{\"canary")).containsExactly(VIEW + "the body is not JSON");
    }

    @Test
    void aReferenceToASchemaThatDoesNotExistIsRefused() {
        assertThat(issue(203, "{\"canary\": 1}")).containsExactly(
                "proofsIssue (POST /proofs) 203: $: the contract does not have #/components/schemas/Absent");
    }

    @Test
    void aBrokenAlternativeIsRefusedAlsoWhenAnotherOneFits() {
        assertThat(issue(207, "{\"proof\": \"canary\"}")).containsExactly(
                "proofsIssue (POST /proofs) 207: $: the contract does not have #/components/schemas/Absent");
        assertThat(issue(208, "{\"proof\": \"canary\"}")).containsExactly(
                "proofsIssue (POST /proofs) 208: $: the contract uses the keyword anyOf, unknown to this check");
    }

    @Test
    void anObjectWhoseTypeIsNotWrittenIsStillChecked() {
        assertThat(issue(206, "{\"name\": \"a\"}")).isEmpty();
        assertThat(issue(206, "{\"other\": \"canary\"}")).containsExactly(
                "proofsIssue (POST /proofs) 206: $.name: is required and absent",
                "proofsIssue (POST /proofs) 206: $.other: is not declared");
        assertThat(issue(206, "\"canary\"")).containsExactly(
                "proofsIssue (POST /proofs) 206: $: is string, declared as \"object\"");
    }

    @Test
    void aKeywordThisCheckDoesNotKnowIsRefusedInsteadOfSkipped() {
        assertThat(issue(202, "\"canary\"")).containsExactly(
                "proofsIssue (POST /proofs) 202: $: the contract uses the keyword anyOf, unknown to this check");
    }
}
