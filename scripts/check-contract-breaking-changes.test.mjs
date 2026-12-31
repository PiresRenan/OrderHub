// Self-test for check-contract-breaking-changes.sh (run with: node --test scripts/). It builds throwaway Git
// repositories. The oasdiff program comes from the OASDIFF variable, then from PATH; with neither, the first test
// fails with a message that says so.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const SCRIPT = fileURLToPath(new URL('./check-contract-breaking-changes.sh', import.meta.url));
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
