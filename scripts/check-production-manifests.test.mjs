// Self-test for check-production-manifests.mjs (run with: node --test scripts/check-production-manifests.test.mjs).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const GUARD = 'scripts/check-production-manifests.mjs';
const DIGEST = 'a'.repeat(64);
const ZEROS = '0'.repeat(64);
const work = mkdtempSync(join(tmpdir(), 'orderhub-manifests-'));
let sequence = 0;

const meta = (name, namespace = 'shop') => ({ name, namespace });

/** A minimal shape that satisfies every rule; each test breaks one thing in a fresh copy of it. */
function good() {
    const podSpec = {
        serviceAccountName: 'orderhub', automountServiceAccountToken: false,
        containers: [{ name: 'orderhub', image: `orderhub@sha256:${DIGEST}` }],
    };
    const deployment = {
        kind: 'Deployment', metadata: meta('orderhub'),
        spec: { template: { spec: structuredClone(podSpec) } },
    };
    deployment.spec.template.spec.terminationGracePeriodSeconds = 35;
    deployment.spec.progressDeadlineSeconds = 300;
    deployment.spec.template.spec.containers[0].startupProbe = { periodSeconds: 2, failureThreshold: 60 };
    deployment.spec.template.spec.containers[0].lifecycle = { preStop: { sleep: { seconds: 5 } } };
    return {
        namespace: {
            kind: 'Namespace',
            metadata: { name: 'shop', labels: { 'pod-security.kubernetes.io/enforce': 'restricted' } },
        },
        deny: {
            kind: 'NetworkPolicy', metadata: meta('default-deny'),
            spec: { podSelector: {}, policyTypes: ['Ingress', 'Egress'] },
        },
        allow: {
            kind: 'NetworkPolicy', metadata: meta('api'),
            spec: {
                podSelector: { matchLabels: { app: 'orderhub' } }, policyTypes: ['Ingress', 'Egress'],
                ingress: [{ from: [{ podSelector: { matchLabels: { app: 'bff' } } }], ports: [{ port: 8443 }] }],
                egress: [{ to: [{ podSelector: { matchLabels: { role: 'database' } } }], ports: [{ port: 5432 }] }],
            },
        },
        account: { kind: 'ServiceAccount', metadata: meta('orderhub'), automountServiceAccountToken: false },
        deployment,
        job: {
            kind: 'Job', metadata: meta('orderhub-migrate'),
            spec: { template: { spec: structuredClone(podSpec) } },
        },
        service: { kind: 'Service', metadata: meta('orderhub'), spec: { type: 'ClusterIP' } },
    };
}

function check(objects, ...options) {
    const path = join(work, `list-${sequence++}.json`);
    writeFileSync(path, JSON.stringify({ apiVersion: 'v1', kind: 'List', items: Object.values(objects) }));
    const result = spawnSync(process.execPath, [GUARD, ...options, path], { encoding: 'utf8' });
    return { status: result.status, output: result.stdout + result.stderr };
}

function rejects(rule, change, ...options) {
    const objects = good();
    change(objects);
    const result = check(objects, ...options);
    assert.equal(result.status, 1, result.output);
    assert.match(result.output, rule);
}

const pod = objects => objects.deployment.spec.template.spec;

test('accepts the good shape, also in release mode', () => {
    for (const options of [[], ['--release']]) {
        const result = check(good(), ...options);
        assert.equal(result.status, 0, result.output);
    }
});

test('rejects a mutable tag', () => {
    rejects(/Deployment\/shop\/orderhub: \[image-digest\] .*orderhub:1\.0\.0/,
        o => { pod(o).containers[0].image = 'orderhub:1.0.0'; });
    rejects(/Job\/shop\/orderhub-migrate: \[image-digest\]/,
        o => { o.job.spec.template.spec.initContainers = [{ name: 'init', image: 'busybox:latest' }]; });
});

test('accepts only the named locally loaded image without a digest', () => {
    const objects = good();
    pod(objects).containers[0].image = 'orderhub:1.0.0';
    assert.equal(check(objects, '--local-image=orderhub:1.0.0').status, 0);
    pod(objects).containers[0].image = 'orderhub:1.0.1';
    assert.equal(check(objects, '--local-image=orderhub:1.0.0').status, 1);
});

test('accepts the unfilled digest only outside release mode', () => {
    const objects = good();
    pod(objects).containers[0].image = `orderhub@sha256:${ZEROS}`;
    assert.equal(check(objects).status, 0);
    rejects(/\[image-placeholder\]/, o => { pod(o).containers[0].image = `orderhub@sha256:${ZEROS}`; }, '--release');
});

test('rejects a namespace without a default-deny policy', () => {
    rejects(/Namespace\/shop: \[default-deny\]/, o => { delete o.deny; });
    rejects(/Namespace\/shop: \[default-deny\]/, o => { o.deny.spec.policyTypes = ['Ingress']; });
});

test('rejects a policy that opens to everything', () => {
    const open = /NetworkPolicy\/shop\/api: \[open-policy\]/;
    rejects(open, o => { o.allow.spec.ingress = [{}]; });
    rejects(open, o => { o.allow.spec.egress = [{ to: [] }]; });
    rejects(open, o => { o.allow.spec.ingress = [{ from: [{ podSelector: {} }] }]; });
    rejects(open, o => { o.allow.spec.ingress = [{ from: [{ namespaceSelector: {} }] }]; });
    rejects(open, o => { o.allow.spec.egress = [{ to: [{ ipBlock: { cidr: '0.0.0.0/0' } }] }]; });
});

test('rejects a rule that opens every port to its peer', () => {
    rejects(/NetworkPolicy\/shop\/api: \[open-ports\] an ingress rule/, o => { delete o.allow.spec.ingress[0].ports; });
    rejects(/NetworkPolicy\/shop\/api: \[open-ports\] an egress rule/, o => { o.allow.spec.egress[0].ports = []; });
    // An entry without a port means every port, and a range opens more than one.
    rejects(/\[open-ports\] an ingress rule/, o => { o.allow.spec.ingress[0].ports = [{}]; });
    rejects(/\[open-ports\] an ingress rule/, o => { o.allow.spec.ingress[0].ports.push({ protocol: 'TCP' }); });
    rejects(/\[open-ports\] an egress rule/, o => { o.allow.spec.egress[0].ports = [{ port: 1, endPort: 65535 }]; });
});

test('rejects a pod without its own service account or with the token mounted', () => {
    rejects(/\[service-account\]/, o => { delete pod(o).serviceAccountName; });
    rejects(/\[service-account\]/, o => { pod(o).serviceAccountName = 'default'; });
    rejects(/\[token\]/, o => { delete pod(o).automountServiceAccountToken; });
    rejects(/ServiceAccount\/shop\/orderhub: \[token\]/, o => { delete o.account.automountServiceAccountToken; });
});

test('rejects a deployment without the pause or the tolerance', () => {
    rejects(/\[pre-stop\]/, o => { delete pod(o).containers[0].lifecycle; });
    rejects(/\[grace-period\]/, o => { pod(o).terminationGracePeriodSeconds = 30; });
});

test('rejects a deployment that may be killed while it is still starting', () => {
    rejects(/\[startup-probe\] container orderhub has no startup probe/, o => { delete pod(o).containers[0].startupProbe; });
    rejects(/\[startup-probe\] container orderhub allows 30s/,
        o => { pod(o).containers[0].startupProbe = { periodSeconds: 1, failureThreshold: 30 }; });
    rejects(/\[progress-deadline\]/, o => { o.deployment.spec.progressDeadlineSeconds = 120; });
});

test('rejects a namespace that does not enforce restricted', () => {
    rejects(/Namespace\/shop: \[restricted\]/, o => { o.namespace.metadata.labels = {}; });
    rejects(/Namespace\/shop: \[restricted\]/, o => { delete o.namespace; });
});

test('rejects secret values, external exposure and host access', () => {
    rejects(/Secret\/shop\/s: \[secret-value\]/,
        o => { o.extra = { kind: 'Secret', metadata: meta('s'), stringData: { a: 'b' } }; });
    rejects(/\[exposure\]/, o => { o.extra = { kind: 'Ingress', metadata: meta('edge') }; });
    rejects(/\[exposure\]/, o => { o.service.spec.type = 'LoadBalancer'; });
    rejects(/\[exposure\]/, o => { o.service.spec.type = 'NodePort'; });
    rejects(/\[host-access\]/, o => { pod(o).volumes = [{ name: 'h', hostPath: { path: '/' } }]; });
    rejects(/\[host-access\]/, o => { pod(o).hostNetwork = true; });
    rejects(/\[host-access\]/, o => { pod(o).containers[0].ports = [{ containerPort: 8443, hostPort: 8443 }]; });
});

test('fails closed on an empty list', () => {
    assert.equal(check({}).status, 1);
});
