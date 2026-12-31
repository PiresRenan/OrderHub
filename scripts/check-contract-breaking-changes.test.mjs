// Self-test for check-contract-breaking-changes.sh (run with: node --test scripts/). It builds throwaway Git
// repositories. The oasdiff program comes from the OASDIFF variable, then from PATH; with neither, the first test
// fails with a message that says so.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const SCRIPT = fileURLToPath(new URL('./check-contract-breaking-changes.sh', import.meta.url));
const SEVERITY_LEVELS = fileURLToPath(new URL('./contract-severity-levels.txt', import.meta.url));
const OASDIFF = process.env.OASDIFF ?? 'oasdiff';
const BASH = process.env.BASH_FOR_TESTS ?? 'bash';
const SNAPSHOT = 'docs/api/openapi.snapshot.json';

const GIT_ENV = {
    GIT_AUTHOR_NAME: 'test', GIT_AUTHOR_EMAIL: 'test@example.test',
    GIT_COMMITTER_NAME: 'test', GIT_COMMITTER_EMAIL: 'test@example.test',
    GIT_CONFIG_GLOBAL: '/dev/null', GIT_CONFIG_SYSTEM: '/dev/null',
};

function git(cwd, ...args) {
    const result = spawnSync('git', args, { cwd, encoding: 'utf8', env: { ...process.env, ...GIT_ENV } });
    assert.equal(result.status, 0, `git ${args.join(' ')}: ${result.stderr}`);
    return result.stdout;
}

function repository() {
    const directory = mkdtempSync(join(tmpdir(), 'contract-check-'));
    git(directory, 'init', '-q', '-b', 'main');
    return directory;
}

function write(directory, path, document) {
    const target = join(directory, path);
    mkdirSync(dirname(target), { recursive: true });
    writeFileSync(target, typeof document === 'string' ? document : `${JSON.stringify(document, null, 2)}\n`);
}

function commit(directory, message) {
    git(directory, 'add', '-A');
    git(directory, 'commit', '-q', '--allow-empty', '-m', message);
}

function contract(extra = {}) {
    const document = {
        openapi: '3.1.0',
        info: { title: 'Sample', version: '1.0.0' },
        paths: {
            '/items': {
                get: {
                    operationId: 'listItems',
                    responses: {
                        200: {
                            description: 'ok',
                            content: {
                                'application/json': {
                                    schema: { type: 'object', required: ['id'], properties: { id: { type: 'string' } } },
                                },
                            },
                        },
                    },
                },
            },
        },
    };
    return { ...document, ...extra };
}

function withExtraPath() {
    const document = contract();
    document.paths['/other'] = {
        get: { operationId: 'readOther', responses: { 200: { description: 'ok' } } },
    };
    document.paths['/items'].get.responses[200].content['application/json'].schema.properties.note = { type: 'string' };
    return document;
}

function withoutItemsPath() {
    const document = contract();
    delete document.paths['/items'];
    document.paths['/other'] = {
        get: { operationId: 'readOther', responses: { 200: { description: 'ok' } } },
    };
    return document;
}

// A release as ADR-0003 says: pre-release goes to main by a merge commit, and the tag is there. HEAD is pre-release,
// which does not contain the tag.
function released() {
    const directory = repository();
    commit(directory, 'first files');
    git(directory, 'switch', '-q', '-c', 'pre-release');
    write(directory, SNAPSHOT, contract());
    commit(directory, 'contract');
    git(directory, 'switch', '-q', 'main');
    git(directory, 'merge', '-q', '--no-ff', '-m', 'promotion', 'pre-release');
    git(directory, 'tag', 'v1.0.0');
    git(directory, 'switch', '-q', 'pre-release');
    return directory;
}

function run(directory, candidate, environment = {}) {
    write(directory, 'candidate.json', candidate);
    return spawnSync(BASH, [SCRIPT, join(directory, 'candidate.json')], {
        cwd: directory,
        encoding: 'utf8',
        env: { ...process.env, ...GIT_ENV, OASDIFF, ...environment },
    });
}

test('oasdiff is available through OASDIFF or PATH', () => {
    const result = spawnSync(OASDIFF, ['--version'], { encoding: 'utf8' });
    assert.equal(result.status, 0, `oasdiff was not found (${OASDIFF}): set OASDIFF to the program or put oasdiff on PATH`);
});

test('without a release tag it says there is nothing to compare with and succeeds', () => {
    const directory = repository();
    write(directory, SNAPSHOT, contract());
    commit(directory, 'first');

    const result = run(directory, contract());

    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /No release tag/);
});

test('tags that are not vMAJOR.MINOR.PATCH are ignored', () => {
    const directory = repository();
    write(directory, SNAPSHOT, contract());
    commit(directory, 'first');
    git(directory, 'tag', 'v1.0.0-rc1');
    git(directory, 'tag', 'release-1');

    const result = run(directory, withoutItemsPath());

    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /No release tag/);
});

test('an unchanged contract passes against the last release', () => {
    const directory = repository();
    write(directory, SNAPSHOT, contract());
    commit(directory, 'release');
    git(directory, 'tag', 'v1.0.0');

    const result = run(directory, contract());

    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /No breaking changes against v1\.0\.0/);
});

test('only additions pass', () => {
    const directory = repository();
    write(directory, SNAPSHOT, contract());
    commit(directory, 'release');
    git(directory, 'tag', 'v1.0.0');

    const result = run(directory, withExtraPath());

    assert.equal(result.status, 0, result.stderr);
});

test('a removed operation fails', () => {
    const directory = repository();
    write(directory, SNAPSHOT, contract());
    commit(directory, 'release');
    git(directory, 'tag', 'v1.0.0');

    const result = run(directory, withoutItemsPath());

    assert.equal(result.status, 1, result.stdout);
    assert.match(result.stderr, /Breaking changes against v1\.0\.0/);
});

test('the highest reachable release is the one compared with', () => {
    const directory = repository();
    write(directory, SNAPSHOT, contract());
    commit(directory, 'release 1.2.0');
    git(directory, 'tag', 'v1.2.0');
    write(directory, SNAPSHOT, withoutItemsPath());
    commit(directory, 'release 1.10.0');
    git(directory, 'tag', 'v1.10.0');

    // The candidate matches v1.10.0 and would break against v1.2.0: only the numerically highest tag passes.
    const result = run(directory, withoutItemsPath());

    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /v1\.10\.0/);
});

test('a release tag that is not in the history of HEAD is refused', () => {
    const directory = repository();
    write(directory, SNAPSHOT, contract());
    commit(directory, 'base');
    git(directory, 'switch', '-q', '-c', 'side');
    commit(directory, 'side release');
    git(directory, 'tag', 'v9.0.0');
    git(directory, 'switch', '-q', 'main');

    const result = run(directory, withoutItemsPath());

    assert.equal(result.status, 1, result.stdout);
    assert.match(result.stderr, /v9\.0\.0 is not in the history of HEAD.*merge commit.*ADR-0003/);
    assert.doesNotMatch(result.stdout, /No release tag/);
});

test('after a merge commit brings main back, a breaking change fails', () => {
    const directory = released();
    git(directory, 'merge', '-q', '--no-ff', '-m', 'main goes back', 'main');

    const result = run(directory, withoutItemsPath());

    assert.equal(result.status, 1, result.stdout);
    assert.match(result.stderr, /Breaking changes against v1\.0\.0/);
});

test('after a squash of main, the release is still not in the history and is refused', () => {
    const directory = released();
    git(directory, 'merge', '-q', '--squash', 'main');
    commit(directory, 'main, squashed');

    const result = run(directory, withoutItemsPath());

    assert.equal(result.status, 1, result.stdout);
    assert.match(result.stderr, /v1\.0\.0 is not in the history of HEAD.*merge commit/);
});

test('a tag without the committed copy fails', () => {
    const directory = repository();
    write(directory, 'README.md', 'no contract here\n');
    commit(directory, 'release');
    git(directory, 'tag', 'v1.0.0');

    const result = run(directory, contract());

    assert.equal(result.status, 1, result.stdout);
    assert.match(result.stderr, /no docs\/api\/openapi\.snapshot\.json/);
});

test('a missing oasdiff fails instead of passing', () => {
    const directory = repository();
    write(directory, SNAPSHOT, contract());
    commit(directory, 'release');
    git(directory, 'tag', 'v1.0.0');

    const result = run(directory, contract(), { OASDIFF: 'oasdiff-that-does-not-exist' });

    assert.equal(result.status, 1, result.stdout);
    assert.match(result.stderr, /oasdiff was not found/);
});

test('a missing candidate is a usage error', () => {
    const directory = repository();
    write(directory, SNAPSHOT, contract());
    commit(directory, 'release');

    const result = spawnSync(BASH, [SCRIPT, join(directory, 'absent.json')], {
        cwd: directory, encoding: 'utf8', env: { ...process.env, ...GIT_ENV, OASDIFF },
    });

    assert.equal(result.status, 2);
    assert.match(result.stderr, /usage/);
});

test('a git failure is an error, not "no release tag"', () => {
    const directory = mkdtempSync(join(tmpdir(), 'contract-check-nogit-'));

    const result = run(directory, contract(), { GIT_CEILING_DIRECTORIES: dirname(directory) });

    assert.notEqual(result.status, 0, result.stdout);
    assert.doesNotMatch(result.stdout, /No release tag/);
});

test('a repository without a commit is an error, not "no release tag"', () => {
    const result = run(repository(), contract());

    assert.notEqual(result.status, 0, result.stdout);
    assert.doesNotMatch(result.stdout, /No release tag/);
});

test('a shallow clone is refused', () => {
    const origin = repository();
    write(origin, SNAPSHOT, contract());
    commit(origin, 'one');
    commit(origin, 'two');
    git(origin, 'tag', 'v1.0.0');
    const clone = mkdtempSync(join(tmpdir(), 'contract-check-shallow-'));
    git(clone, 'clone', '-q', '--depth', '1', `file://${origin.replaceAll('\\', '/')}`, 'work');

    const result = run(join(clone, 'work'), contract());

    assert.equal(result.status, 1, result.stdout);
    assert.match(result.stderr, /shallow clone/);
});

test('a higher major version shows the breaking changes and still passes', () => {
    const directory = repository();
    write(directory, SNAPSHOT, contract());
    commit(directory, 'release');
    git(directory, 'tag', 'v1.4.0');
    const next = withoutItemsPath();
    next.info.version = '2.0.0';

    const result = run(directory, next);

    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stderr, /new major version/);
});

test('a comparison that did not run fails, also for a new major version', () => {
    const directory = repository();
    write(directory, SNAPSHOT, contract());
    commit(directory, 'release');
    git(directory, 'tag', 'v1.4.0');
    const next = contract();
    next.info.version = '2.0.0';
    next.paths['/items'].get.responses[200].content['application/json'].schema = {
        $ref: '#/components/schemas/Missing',
    };

    const result = run(directory, next);

    assert.equal(result.status, 1, result.stderr);
    assert.match(result.stderr, /could not compare/);
    assert.doesNotMatch(result.stderr, /allowed/);
});

test('a breaking change in a 1.x candidate still fails', () => {
    const directory = repository();
    write(directory, SNAPSHOT, contract());
    commit(directory, 'release');
    git(directory, 'tag', 'v1.4.0');
    const next = withoutItemsPath();
    next.info.version = '1.5.0';

    const result = run(directory, next);

    assert.equal(result.status, 1, result.stdout);
});

const ref = (schema) => ({ $ref: `#/components/schemas/${schema}` });
const json = (schema) => ({ 'application/json': { schema } });

// One of each thing that the raised rules are about.
function fullContract() {
    return {
        openapi: '3.1.0',
        info: { title: 'Sample', version: '1.4.0' },
        paths: {
            '/items': {
                get: {
                    operationId: 'readItem',
                    parameters: [
                        { name: 'limit', in: 'query', schema: { type: 'integer' } },
                        { name: 'page', in: 'query', deprecated: true, schema: { type: 'integer' } },
                        {
                            name: 'filter', in: 'query', style: 'deepObject',
                            schema: { type: 'object', properties: { name: { type: 'string' }, state: { type: 'string' } } },
                        },
                    ],
                    responses: {
                        200: {
                            description: 'ok',
                            headers: { 'Retry-After': { schema: { type: 'string' } } },
                            content: json(ref('Item')),
                        },
                        404: { description: 'absent', content: json(ref('Problem')) },
                    },
                },
                post: {
                    operationId: 'createItem',
                    deprecated: true,
                    requestBody: { required: true, content: json(ref('NewItem')) },
                    responses: { 200: { description: 'ok', content: json({ oneOf: [ref('First'), ref('Repeated')] }) } },
                },
            },
            '/old-items': {
                get: { operationId: 'readOldItem', deprecated: true, responses: { 200: { description: 'ok' } } },
            },
        },
        components: {
            schemas: {
                Item: {
                    type: 'object',
                    required: ['id', 'oldId', 'hidden'],
                    properties: {
                        id: { type: 'string' },
                        oldId: { type: 'string', deprecated: true },
                        note: { type: 'string' },
                        code: { type: 'string', pattern: '^[A-Z]+$' },
                        hidden: { type: 'string', writeOnly: true },
                        hint: { type: 'string', writeOnly: true },
                        answer: { oneOf: [ref('First'), ref('Repeated')] },
                    },
                },
                NewItem: {
                    type: 'object',
                    required: ['id'],
                    properties: {
                        id: { type: 'string' },
                        oldId: { type: 'string', deprecated: true },
                        note: { type: 'string' },
                        code: { type: 'string', pattern: '^[A-Z]+$' },
                    },
                },
                Problem: { type: 'object', properties: { title: { type: 'string' } } },
                First: { type: 'object', required: ['one'], properties: { one: { type: 'string' } } },
                Repeated: { type: 'object', required: ['two'], properties: { two: { type: 'string' } } },
            },
        },
    };
}

const read = (document) => document.paths['/items'].get;
const create = (document) => document.paths['/items'].post;
const fields = (document, schema) => document.components.schemas[schema].properties;

function withoutParameter(document, name) {
    read(document).parameters = read(document).parameters.filter((parameter) => parameter.name !== name);
}

function withoutRequired(document, name) {
    const item = document.components.schemas.Item;
    delete item.properties[name];
    item.required = item.required.filter((field) => field !== name);
}

// Each rule of contract-severity-levels.txt, with a change that docs/api/compatibility.md forbids in 1.x and that
// oasdiff, without the file, accepts or only warns about.
const RAISED = {
    'api-removed-with-deprecation': (document) => { delete document.paths['/items'].post; },
    'api-path-removed-with-deprecation': (document) => { delete document.paths['/old-items']; },
    'api-operation-id-removed': (document) => { read(document).operationId = 'getItem'; },
    'api-schema-removed': (document) => {
        const { schemas } = document.components;
        schemas.Fault = schemas.Problem;
        delete schemas.Problem;
        read(document).responses[404].content = json(ref('Fault'));
    },
    'request-parameter-removed': (document) => withoutParameter(document, 'limit'),
    'request-parameter-removed-with-deprecation': (document) => withoutParameter(document, 'page'),
    'request-parameter-property-removed': (document) => { delete read(document).parameters[2].schema.properties.state; },
    'request-property-removed': (document) => { delete fields(document, 'NewItem').note; },
    'request-property-removed-with-deprecation': (document) => { delete fields(document, 'NewItem').oldId; },
    'request-optional-property-became-read-only': (document) => { fields(document, 'NewItem').note.readOnly = true; },
    'request-required-property-became-read-only': (document) => { fields(document, 'NewItem').id.readOnly = true; },
    'response-success-status-added': (document) => { read(document).responses[206] = { description: 'a part' }; },
    'response-non-success-status-removed': (document) => { delete read(document).responses[404]; },
    'response-media-type-added': (document) => {
        read(document).responses[200].content['text/csv'] = { schema: { type: 'string' } };
    },
    'response-media-type-name-specialized': (document) => {
        read(document).responses[200].content = { 'application/vnd.sample+json': { schema: ref('Item') } };
    },
    'optional-response-header-removed': (document) => { delete read(document).responses[200].headers; },
    'response-header-type-compatible': (document) => {
        read(document).responses[200].headers['Retry-After'].schema.type = 'integer';
    },
    'response-required-property-removed-with-deprecation': (document) => withoutRequired(document, 'oldId'),
    'response-optional-property-removed': (document) => { delete fields(document, 'Item').note; },
    'response-required-write-only-property-removed': (document) => withoutRequired(document, 'hidden'),
    'response-optional-write-only-property-removed': (document) => { delete fields(document, 'Item').hint; },
    'response-optional-property-became-write-only': (document) => { fields(document, 'Item').note.writeOnly = true; },
    'response-body-one-of-removed': (document) => {
        create(document).responses[200].content['application/json'].schema.oneOf.pop();
    },
    'response-property-one-of-removed': (document) => { fields(document, 'Item').answer.oneOf.pop(); },
    'response-body-wrapped-in-one-of-original-preserved': (document) => {
        read(document).responses[200].content = json({ oneOf: [ref('Item'), ref('First')] });
    },
    'response-property-pattern-changed': (document) => { fields(document, 'Item').code.pattern = '^[A-Z0-9]+$'; },
};

// What 1.x may do. The last two are why their rules are not raised: a new pattern may accept more, and a header that
// gains a format has the rule of a header that loses its type.
const ALLOWED = {
    'a new operation': (document) => {
        document.paths['/new-items'] = { get: { operationId: 'readNewItem', responses: { 200: { description: 'ok' } } } };
    },
    'an optional request field': (document) => { fields(document, 'NewItem').extra = { type: 'string' }; },
    'an optional parameter': (document) => {
        read(document).parameters.push({ name: 'extra', in: 'query', schema: { type: 'string' } });
    },
    'a response field': (document) => { fields(document, 'Item').extra = { type: 'string' }; },
    'an error status': (document) => {
        read(document).responses[409] = { description: 'conflict', content: json(ref('Problem')) };
    },
    'an operation that is now deprecated': (document) => { read(document).deprecated = true; },
    'a parameter that is now deprecated': (document) => { read(document).parameters[0].deprecated = true; },
    'a request field that is now deprecated': (document) => { fields(document, 'NewItem').note.deprecated = true; },
    'a response field that is now deprecated': (document) => { fields(document, 'Item').note.deprecated = true; },
    'a request pattern that changes': (document) => { fields(document, 'NewItem').code.pattern = '^[A-Z0-9]+$'; },
    'a response header that gains a format': (document) => {
        read(document).responses[200].headers['Retry-After'].schema.format = 'http-date';
    },
};

function runAgainstFullContract(change) {
    const directory = repository();
    write(directory, SNAPSHOT, fullContract());
    commit(directory, 'release');
    git(directory, 'tag', 'v1.4.0');
    const next = fullContract();
    change(next);
    return run(directory, next);
}

test('each raised rule has a case', () => {
    const lines = readFileSync(SEVERITY_LEVELS, 'utf8').trimEnd().split(/\r?\n/);

    assert.deepEqual(lines, Object.keys(RAISED).map((rule) => `${rule} err`));
});

for (const [rule, change] of Object.entries(RAISED)) {
    test(`1.x refuses ${rule}`, () => {
        const result = runAgainstFullContract(change);

        assert.equal(result.status, 1, result.stdout);
        const reported = [...result.stdout.matchAll(/\[([a-z-]+)\]/g)].map((match) => match[1]);
        assert.deepEqual([...new Set(reported)], [rule], result.stdout);
        assert.match(result.stderr, /Breaking changes against v1\.4\.0/);
    });
}

for (const [description, change] of Object.entries(ALLOWED)) {
    test(`1.x accepts ${description}`, () => {
        const result = runAgainstFullContract(change);

        assert.equal(result.status, 0, result.stdout);
        assert.match(result.stdout, /No breaking changes against v1\.4\.0/);
    });
}

test('a higher major version shows a change that only the raised rules find and still passes', () => {
    const result = runAgainstFullContract((document) => {
        document.info.version = '2.0.0';
        RAISED['api-removed-with-deprecation'](document);
    });

    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /\[api-removed-with-deprecation\]/);
    assert.match(result.stderr, /new major version/);
});

const COMMITTED = JSON.parse(readFileSync(new URL('../docs/api/openapi.snapshot.json', import.meta.url), 'utf8'));
const EXTRA = { type: 'object', properties: { extra: { type: 'string' } } };

function inAllOf(document, name, member) {
    const { schemas } = document.components;
    schemas[name] = { allOf: [schemas[name], member] };
}

function besideTheReference(document, name, keywords) {
    const media = Object.values(document.paths).flatMap((path) => Object.values(path))
        .flatMap((operation) => Object.values(operation.responses))
        .flatMap((response) => Object.values(response.content ?? {}))
        .find(({ schema }) => schema.$ref === `#/components/schemas/${name}`);
    Object.assign(media.schema, keywords);
}

// What oasdiff does not see, or sees only with one of its options, on the real contract; and the keyword in each kind of
// place. Each value is where the message has to point.
const COMPOSED = {
    'a closed request that needs one more field': ['/components/schemas/CreateOrderRequest/allOf',
        (document) => inAllOf(document, 'CreateOrderRequest', { ...EXTRA, required: ['extra'] })],
    'a closed response that gains a field': ['/components/schemas/StaffProvisioningIssuanceIssued/allOf',
        (document) => inAllOf(document, 'StaffProvisioningIssuanceIssued', EXTRA)],
    'an open response that loses a required field': ['/components/schemas/TenantCustomerPage/allOf', (document) => {
        const page = document.components.schemas.TenantCustomerPage;
        delete page.properties[page.required.shift()];
        inAllOf(document, 'TenantCustomerPage', EXTRA);
    }],
    'an open response that gains a field': ['/components/schemas/OrderResponse/allOf',
        (document) => inAllOf(document, 'OrderResponse', EXTRA)],
    'an anyOf': ['/components/schemas/New/anyOf',
        (document) => { document.components.schemas.New = { anyOf: [EXTRA] }; }],
    'the schema of a parameter': ['/paths/~1new/get/parameters/0/schema/anyOf',
        (document) => { document.paths['/new'] = { get: { parameters: [{ name: 'a', in: 'query', schema: { anyOf: [EXTRA] } }] } }; }],
    'the header of a default response': ['/paths/~1new/get/responses/default/headers/A/schema/allOf',
        (document) => { document.paths['/new'] = { get: { responses: { default: { headers: { A: { schema: { allOf: [EXTRA] } } } } } } }; }],
    'a response that loses a required field, with a type beside its $ref': [
        '/paths/~1administration~1tenants~1{tenantId}~1customers/get/responses/200/content/application~1json/schema/$ref',
        (document) => {
            const page = document.components.schemas.TenantCustomerPage;
            delete page.properties[page.required.shift()];
            besideTheReference(document, 'TenantCustomerPage', { type: 'object' });
        }],
    'an unknown keyword beside a $ref with a description': ['/components/schemas/New/items/$ref', (document) => {
        document.components.schemas.New = {
            type: 'array', items: { $ref: '#/components/schemas/OrderResponse', description: 'x', unknownKeyword: 1 },
        };
    }],
    'the items of a field named like a data keyword': ['/components/schemas/New/properties/example/items/allOf',
        (document) => { document.components.schemas.New = { properties: { example: { type: 'array', items: { allOf: [EXTRA] } } } }; }],
};

for (const [description, [place, change]] of Object.entries(COMPOSED)) {
    test(`composition is refused, in 1.x, in a new major version and without a tag: ${description}`, () => {
        const directory = repository();
        write(directory, SNAPSHOT, COMMITTED);
        commit(directory, 'contract');
        const next = structuredClone(COMMITTED);
        change(next);
        const major = structuredClone(next);
        major.info.version = '2.0.0';

        const results = [run(directory, next)];
        git(directory, 'tag', 'v1.0.0');
        results.push(run(directory, next), run(directory, major));

        for (const result of results) {
            assert.equal(result.status, 1, result.stdout);
            assert.ok(result.stderr.includes(`at ${place}:`), result.stderr);
            assert.match(result.stderr, /oneOf.*docs\/api\/compatibility\.md/);
            assert.doesNotMatch(result.stdout, /No release tag|Comparing/);
        }
    });
}

test('the committed contract, and names and data that only look like composition, are not refused', () => {
    const directory = repository();
    const next = structuredClone(COMMITTED);
    const data = { allOf: [1], anyOf: [2], $ref: 'x', type: 'y' };
    const order = { $ref: '#/components/schemas/OrderResponse' };
    next.components.schemas.New = {
        description: '"allOf": []',
        properties: {
            allOf: { type: 'string' }, anyOf: { type: 'array', items: { type: 'string' } }, $ref: { type: 'string' },
            a: { ...order, description: 'x' }, b: { ...order, summary: 'x' }, c: { ...order, description: 'x', summary: 'x' },
        },
        required: ['allOf', 'anyOf'],
        dependentRequired: { allOf: ['anyOf'] },
        default: data, example: data, examples: [data], enum: ['allOf', data],
    };
    commit(directory, 'first');

    for (const document of [COMMITTED, next]) {
        const result = run(directory, document);

        assert.equal(result.status, 0, result.stderr);
        assert.match(result.stdout, /No release tag/);
    }
});

test('a candidate that is not a JSON object is refused, also without a tag', () => {
    const directory = repository();
    commit(directory, 'first');

    for (const text of ['openapi: 3.1.0\n', '{"openapi": ', '', '[]', 'null']) {
        const result = run(directory, text);

        assert.equal(result.status, 1, `${text}: ${result.stdout}`);
        assert.match(result.stderr, /not a readable JSON document/);
    }
});
