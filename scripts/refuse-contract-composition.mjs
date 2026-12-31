// Refuses an OpenAPI document that has, at any depth, an allOf, an anyOf or a $ref with another keyword beside it, which
// means the same as an allOf. Used by scripts/check-contract-breaking-changes.sh and exercised by its test.
// Usage: node scripts/refuse-contract-composition.mjs <openapi.json>
// Exit 0 when there is none. Otherwise, and for a file that is not a JSON object, exit 1 with a message.
import { readFileSync } from 'node:fs';

// The keys of these objects are names, not keywords: a field may be called "allOf" and a response "default".
const NAMES = new Set(['properties', 'patternProperties', 'dependentSchemas', 'dependentRequired', 'dependencies', '$defs',
    'definitions', 'schemas', 'responses', 'parameters', 'headers', 'requestBodies', 'securitySchemes', 'links', 'callbacks',
    'pathItems', 'paths', 'webhooks', 'content', 'encoding', 'variables']);
// The values of these keywords are data, not schemas.
const DATA = new Set(['default', 'example', 'examples', 'enum', 'const']);
// Only these may be beside a $ref: they are text for the reader.
const BESIDE_REFERENCE = new Set(['$ref', 'description', 'summary']);

function find(node, place, names) {
    if (node === null || typeof node !== 'object') return null;
    if (!names && typeof node.$ref === 'string' && Object.keys(node).some((key) => !BESIDE_REFERENCE.has(key))) {
        return `${place}/$ref`;
    }
    for (const [key, value] of Object.entries(node)) {
        const here = `${place}/${key.replaceAll('~', '~0').replaceAll('/', '~1')}`;
        if (!names && (key === 'allOf' || key === 'anyOf') && Array.isArray(value)) return here;
        if (!names && DATA.has(key)) continue;
        const found = find(value, here, !names && !Array.isArray(node) && !Array.isArray(value) && NAMES.has(key));
        if (found) return found;
    }
    return null;
}

function fail(message) {
    console.error(message);
    process.exit(1);
}

let document;
try {
    document = JSON.parse(readFileSync(process.argv[2], 'utf8'));
} catch {
    document = null;
}
if (document === null || typeof document !== 'object' || Array.isArray(document)) {
    fail(`The candidate is not a readable JSON document: ${process.argv[2]}`);
}
const place = find(document, '', false);
if (place) {
    fail(`The contract has composition at ${place}: the comparison with a release does not see every break inside an `
        + 'allOf or an anyOf, or beside a $ref. Write the fields in the schema itself, use oneOf for a choice, and leave only '
        + 'description and summary beside a $ref (docs/api/compatibility.md).');
}
