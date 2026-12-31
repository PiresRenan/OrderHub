package io.github.piresrenan.orderhub.development;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Compares a real response with the committed contract, {@code docs/api/openapi.snapshot.json}.
 *
 * <p>The status and the media type must be declared, and the body must have the declared shape: the type, null only
 * where it is declared, every required field, no field that is not declared, {@code enum}, {@code const}, exactly one
 * alternative of {@code oneOf}, and the formats {@code uuid} and {@code date-time}. The headers of the response are not
 * compared, and neither are lengths, ranges and patterns. A route that is not in the contract is ignored.
 *
 * <p>A message names the operation, the status and the path of the field, and never a value: some responses carry a
 * one-time credential.
 */
final class ContractConformance {

    private static final Path SNAPSHOT = Path.of("docs", "api", "openapi.snapshot.json");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JsonNode OBJECT = JSON.readTree("\"object\"");
    private static final Pattern UUID = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Pattern DATE_TIME = Pattern.compile(
            "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?(Z|[+-]\\d{2}:\\d{2})");

    /** The keywords that are checked or left out on purpose; another one is refused instead of skipped in silence. */
    private static final Set<String> KEYWORDS = Set.of("$ref", "additionalProperties", "const", "default",
            "description", "enum", "format", "items", "maxItems", "maxLength", "maximum", "minItems", "minLength",
            "minimum", "not", "oneOf", "pattern", "properties", "required", "type", "uniqueItems", "writeOnly");

    private final JsonNode contract;

    ContractConformance(JsonNode contract) {
        this.contract = contract;
    }

    /** Reads the copy of the contract that is committed. */
    static ContractConformance ofSnapshot() throws IOException {
        return new ContractConformance(JSON.readTree(Files.readString(SNAPSHOT, StandardCharsets.UTF_8)));
    }

    /** Fails with every difference between the response and the contract. */
    void check(HttpResponse<String> response) {
        var problems = problems(response.request().method(), response.uri().getRawPath(), response.statusCode(),
                response.headers().firstValue("Content-Type").orElse(""), response.body());
        if (!problems.isEmpty()) {
            throw new AssertionError("The response is not what the contract declares:\n" + String.join("\n", problems));
        }
    }

    /** The differences between one response and the contract; none when the contract does not have the route. */
    List<String> problems(String method, String path, int status, String contentType, String body) {
        var template = template(method, path);
        if (template == null) {
            return List.of();
        }
        var operation = contract.get("paths").get(template).get(method.toLowerCase(Locale.ROOT));
        var problems = new ArrayList<String>();
        var response = operation.get("responses").get(Integer.toString(status));
        if (response == null) {
            problems.add("the status is not declared");
        } else if (!response.has("content")) {
            if (!body.isEmpty()) {
                problems.add("the response has a body and none is declared");
            }
        } else {
            var media = response.get("content").get(contentType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT));
            if (media == null) {
                problems.add("the media type is not declared");
            } else {
                body(media.get("schema"), body, problems);
            }
        }
        var label = "%s (%s %s) %d: ".formatted(operation.path("operationId").asString(), method, template, status);
        return problems.stream().map(label::concat).toList();
    }

    /** The path template that serves a request: of those that fit, the one with the most literal segments. */
    private String template(String method, String path) {
        String best = null;
        var most = -1;
        for (var entry : contract.get("paths").properties()) {
            var literals = literalSegments(entry.getKey(), path);
            if (literals > most && entry.getValue().has(method.toLowerCase(Locale.ROOT))) {
                best = entry.getKey();
                most = literals;
            }
        }
        return best;
    }

    /** How many literal segments a template shares with a path, or -1 when it does not fit. */
    private static int literalSegments(String template, String path) {
        var expected = template.split("/", -1);
        var actual = path.split("/", -1);
        if (expected.length != actual.length) {
            return -1;
        }
        var literals = 0;
        for (var index = 0; index < expected.length; index++) {
            if (expected[index].equals(actual[index])) {
                literals++;
            } else if (!expected[index].startsWith("{") || actual[index].isEmpty()) {
                return -1;
            }
        }
        return literals;
    }

    /** Parses and checks a declared body. The parser failure is dropped, because its message quotes the text. */
    private void body(JsonNode schema, String body, List<String> problems) {
        JsonNode value;
        try {
            value = JSON.readTree(body);
        } catch (JacksonException unreadable) {
            problems.add("the body is not JSON");
            return;
        }
        if (value.isMissingNode()) {
            problems.add("the declared body is absent");
            return;
        }
        try {
            value(schema, value, "$", problems);
        } catch (BrokenContract broken) {
            problems.add(broken.getMessage());
        }
    }

    /**
     * A schema that this check cannot apply. It ends the comparison, also from inside an alternative of
     * {@code oneOf}, where a mere difference only says that another alternative has to fit.
     */
    private static final class BrokenContract extends RuntimeException {
        BrokenContract(String problem) {
            super(problem);
        }
    }

    /** Adds one line for each difference between a value and a schema of the contract. */
    private void value(JsonNode schema, JsonNode value, String path, List<String> problems) {
        for (var keyword : schema.propertyNames()) {
            if (!KEYWORDS.contains(keyword)) {
                throw new BrokenContract(path + ": the contract uses the keyword " + keyword
                        + ", unknown to this check");
            }
        }
        if (schema.has("$ref")) {
            var reference = schema.get("$ref").asString();
            var target = contract.at(reference.substring(1));
            if (target.isMissingNode()) {
                throw new BrokenContract(path + ": the contract does not have " + reference);
            }
            value(target, value, path, problems);
        }
        // A schema with fields describes an object, also when it does not write its type.
        var type = schema.has("properties") && !schema.has("type") ? OBJECT : schema.get("type");
        if (type != null && !hasType(type, value)) {
            problems.add(path + ": is " + value.getNodeType().name().toLowerCase(Locale.ROOT)
                    + ", declared as " + type);
            return;
        }
        if (schema.has("enum") && schema.get("enum").valueStream().noneMatch(value::equals)) {
            problems.add(path + ": is not one of the declared values");
        }
        if (schema.has("const") && !schema.get("const").equals(value)) {
            problems.add(path + ": is not the declared constant");
        }
        if (value.isString() && !hasFormat(schema.path("format").asString(""), value.asString())) {
            problems.add(path + ": does not have the format " + schema.get("format").asString());
        }
        if (schema.has("oneOf")) {
            var matches = schema.get("oneOf").valueStream().filter(alternative -> {
                var differences = new ArrayList<String>();
                value(alternative, value, path, differences);
                return differences.isEmpty();
            }).count();
            if (matches != 1) {
                problems.add(path + ": fits " + matches + " alternatives of oneOf, not exactly one");
            }
        }
        if (value.isObject() && type != null) {
            fields(schema, value, path, problems);
        }
        if (value.isArray() && schema.has("items")) {
            for (var index = 0; index < value.size(); index++) {
                value(schema.get("items"), value.get(index), path + "[" + index + "]", problems);
            }
        }
    }

    /** Checks the required, the undeclared and each declared field of an object. */
    private void fields(JsonNode schema, JsonNode value, String path, List<String> problems) {
        for (var required : schema.path("required")) {
            if (!value.has(required.asString())) {
                problems.add(path + "." + required.asString() + ": is required and absent");
            }
        }
        for (var name : value.propertyNames()) {
            var declared = schema.path("properties").get(name);
            if (declared == null) {
                problems.add(path + "." + name + ": is not declared");
            } else {
                value(declared, value.get(name), path + "." + name, problems);
            }
        }
    }

    /** Whether the value has the declared type, or one of the declared types. */
    private static boolean hasType(JsonNode type, JsonNode value) {
        if (type.isArray()) {
            return type.valueStream().anyMatch(one -> hasType(one, value));
        }
        return switch (type.asString()) {
            case "string" -> value.isString();
            case "integer" -> value.isIntegralNumber();
            case "number" -> value.isNumber();
            case "boolean" -> value.isBoolean();
            case "object" -> value.isObject();
            case "array" -> value.isArray();
            case "null" -> value.isNull();
            default -> false;
        };
    }

    /** Whether the text has the format; only {@code uuid} and {@code date-time} are checked. */
    private static boolean hasFormat(String format, String text) {
        return switch (format) {
            case "uuid" -> UUID.matcher(text).matches();
            case "date-time" -> DATE_TIME.matcher(text).matches() && isDate(text);
            default -> true;
        };
    }

    /** Whether the text is a real instant. The parser failure is dropped, because its message quotes the text. */
    private static boolean isDate(String text) {
        try {
            OffsetDateTime.parse(text);
            return true;
        } catch (DateTimeParseException impossible) {
            return false;
        }
    }
}
