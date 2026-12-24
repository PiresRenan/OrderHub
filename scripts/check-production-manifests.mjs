// Checks rendered Kubernetes manifests against the production rules of OrderHub that the API server does not enforce.
// Usage: node scripts/check-production-manifests.mjs [--release] [--local-image=<ref>] <list.json>...
// Each file is the JSON of `kubectl apply --dry-run=server -o json`; all files are judged together. --release also
// rejects the all-zero digest placeholder. --local-image names the one image a rehearsal cluster loads without a
// digest. Exit 1 lists every violation; exit 2 means the input could not be read.
import { readFileSync } from 'node:fs';

const PINNED = /@sha256:[0-9a-f]{64}$/;
const PLACEHOLDER = `@sha256:${'0'.repeat(64)}`;
const ENFORCE = 'pod-security.kubernetes.io/enforce';
// The application's shutdown budget plus its margin; the preStop pause comes on top of it.
const SHUTDOWN_SECONDS = 30;
// A CPU-limited replica takes about 46 s to start; a slow node needs room above that.
const STARTUP_SECONDS = 90;

let release = false;
let localImage;
const files = [];
for (const argument of process.argv.slice(2)) {
    if (argument === '--release') release = true;
    else if (argument.startsWith('--local-image=')) localImage = argument.slice('--local-image='.length);
    else files.push(argument);
}

let objects;
try {
    if (files.length === 0) throw new Error('no input file');
    objects = files.flatMap(file => {
        const document = JSON.parse(readFileSync(file, 'utf8'));
        return document.kind === 'List' ? document.items : [document];
    });
} catch (error) {
    console.error(`Cannot read the manifests: ${error.message}`);
    process.exit(2);
}

const violations = [];
const report = (object, rule, message) => {
    const { namespace, name } = object.metadata;
    const path = [object.kind, object.kind === 'Namespace' ? undefined : namespace, name].filter(Boolean).join('/');
    violations.push(`${path}: [${rule}] ${message}`);
};

const podSpecOf = object => {
    if (object.kind === 'Pod') return object.spec;
    if (object.kind === 'CronJob') return object.spec.jobTemplate.spec.template.spec;
    return ['Deployment', 'StatefulSet', 'DaemonSet', 'ReplicaSet', 'Job'].includes(object.kind)
        ? object.spec.template.spec : undefined;
};

const isEmpty = selector => !Object.keys(selector.matchLabels ?? {}).length && !selector.matchExpressions?.length;

const opensToAll = ({ podSelector, namespaceSelector, ipBlock }) => {
    if (ipBlock) return ['0.0.0.0/0', '::/0'].includes(ipBlock.cidr);
    if (namespaceSelector) return isEmpty(namespaceSelector) && (!podSelector || isEmpty(podSelector));
    return !podSelector || isEmpty(podSelector);
};

function checkPod(object, spec) {
    for (const container of [...(spec.initContainers ?? []), ...spec.containers]) {
        if (container.image !== localImage && !PINNED.test(container.image)) {
            report(object, 'image-digest', `image ${container.image} is not pinned by sha256 digest`);
        }
        if (release && container.image.endsWith(PLACEHOLDER)) {
            report(object, 'image-placeholder', `image ${container.image} still has the placeholder digest`);
        }
        if (container.ports?.some(port => port.hostPort)) report(object, 'host-access', 'uses a host port');
    }
    if (!spec.serviceAccountName || spec.serviceAccountName === 'default') {
        report(object, 'service-account', 'has no service account of its own');
    }
    if (spec.automountServiceAccountToken !== false) report(object, 'token', 'mounts the service account token');
    if (spec.hostNetwork || spec.hostPID || spec.hostIPC) report(object, 'host-access', 'shares a host namespace');
    if (spec.volumes?.some(volume => volume.hostPath)) report(object, 'host-access', 'mounts a hostPath volume');
}

function checkShutdown(object, spec) {
    let longest = 0;
    for (const container of spec.containers) {
        const seconds = container.lifecycle?.preStop?.sleep?.seconds ?? 0;
        if (!seconds) report(object, 'pre-stop', `container ${container.name} has no preStop sleep`);
        longest = Math.max(longest, seconds);
    }
    const grace = spec.terminationGracePeriodSeconds ?? SHUTDOWN_SECONDS;
    if (grace < SHUTDOWN_SECONDS + longest) {
        report(object, 'grace-period', `${grace}s is shorter than ${SHUTDOWN_SECONDS}s plus the ${longest}s pause`);
    }
}

function checkStartup(object, spec) {
    let longest = 0;
    for (const container of spec.containers) {
        const probe = container.startupProbe;
        if (!probe) {
            report(object, 'startup-probe', `container ${container.name} has no startup probe`);
            continue;
        }
        const seconds = (probe.initialDelaySeconds ?? 0) + (probe.periodSeconds ?? 10) * (probe.failureThreshold ?? 3);
        if (seconds < STARTUP_SECONDS) {
            report(object, 'startup-probe',
                `container ${container.name} allows ${seconds}s to start, less than ${STARTUP_SECONDS}s`);
        }
        longest = Math.max(longest, seconds);
    }
    const deadline = object.spec.progressDeadlineSeconds ?? 600;
    if (deadline <= longest) {
        report(object, 'progress-deadline', `${deadline}s is not longer than the ${longest}s startup window`);
    }
}

function checkPolicy(object) {
    for (const [direction, peers] of [['ingress', 'from'], ['egress', 'to']]) {
        for (const rule of object.spec[direction] ?? []) {
            if (!rule[peers]?.length || rule[peers].some(opensToAll)) {
                report(object, 'open-policy', `an ${direction} rule opens to everything`);
            }
            // Kubernetes reads an entry without a port as every port, and endPort as a range.
            if (!rule.ports?.length || rule.ports.some(entry => !entry?.port || entry.endPort !== undefined)) {
                report(object, 'open-ports', `an ${direction} rule does not name each port it opens`);
            }
        }
    }
}

const deniesAll = ({ spec }) => isEmpty(spec.podSelector) && !spec.ingress?.length && !spec.egress?.length
    && ['Ingress', 'Egress'].every(type => spec.policyTypes?.includes(type));

const workloadNamespaces = new Set();
for (const object of objects) {
    const spec = podSpecOf(object);
    if (spec) {
        workloadNamespaces.add(object.metadata.namespace);
        checkPod(object, spec);
    }
    if (object.kind === 'Deployment') {
        checkShutdown(object, spec);
        checkStartup(object, spec);
    }
    if (object.kind === 'NetworkPolicy') checkPolicy(object);
    if (object.kind === 'ServiceAccount' && object.automountServiceAccountToken !== false) {
        report(object, 'token', 'mounts the service account token');
    }
    if (object.kind === 'Secret' && (object.data || object.stringData)) {
        report(object, 'secret-value', 'carries secret values');
    }
    if (object.kind === 'Ingress' || (object.kind === 'Service'
        && ['LoadBalancer', 'NodePort'].includes(object.spec.type))) {
        report(object, 'exposure', 'exposes the application outside the cluster');
    }
    if (object.kind === 'Namespace' && object.metadata.labels?.[ENFORCE] !== 'restricted') {
        report(object, 'restricted', `does not set ${ENFORCE}: restricted`);
    }
}

if (workloadNamespaces.size === 0) violations.push('input: [empty] no workload to check');
for (const namespace of workloadNamespaces) {
    const subject = { kind: 'Namespace', metadata: { name: namespace ?? '(none)' } };
    if (!objects.some(o => o.kind === 'NetworkPolicy' && o.metadata.namespace === namespace && deniesAll(o))) {
        report(subject, 'default-deny', 'has no policy that denies all ingress and egress');
    }
    if (!objects.some(o => o.kind === 'Namespace' && o.metadata.name === namespace)) {
        report(subject, 'restricted', 'has workloads but its Namespace object is not in the input');
    }
}

if (violations.length) {
    console.error(violations.join('\n'));
    process.exit(1);
}
console.log(`Production manifest rules passed for ${objects.length} objects.`);
