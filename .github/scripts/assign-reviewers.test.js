// Copyright 2026 The Chromium Authors. All rights reserved.
// Use of this source code is governed by a BSD-style license that can be
// found in the LICENSE file.

// Run with: node --test .github/scripts/*.test.js
'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const run = require('./assign-reviewers.js');
const {classify, pickReviewer, decide, quickSkip, loadConfig, isTransient, waitingSince} = run;

// Mirrors .github/assign-reviewers.yml, so the tests don't depend on a YAML parser.
// A separate test (below) checks the real file when `yq` is installed.
const RAW_CONFIG = {
  lanes: {lsp: ['helin24'], build: ['pq'], default: ['pq', 'helin24']},
  substitutes: {build: ['helin24']},
  fallback: ['pq', 'helin24'],
  codeowners: ['pq', 'helin24'],
  lspAuthors: [],
  buildBotAuthors: ['dependabot[bot]', 'flutteractionsbot'],
  lspPaths: ['/lsp/', 'platform-lsp', '/dartlsp/', '/DartLsp[^/]*$'],
  buildPaths: [
    '(^|/)(build\\.gradle(\\.kts)?|settings\\.gradle(\\.kts)?|gradle\\.properties|gradlew(\\.bat)?|libs\\.versions\\.toml)$',
    '^(gradle|kokoro|\\.github|third_party/gradle)/',
    '^(third_party/)?tool/(?!baseline/)',
  ],
  skipLabels: ['blocked', 'waiting for customer response'],
  maxWritesPerRun: 5,
  staleAfterHours: 2,
  watchRepo: 'flutter/dart-intellij-third-party',
};
const config = loadConfig(RAW_CONFIG);
// Most run() tests don't care about the twin-repo check.
const noWatch = loadConfig({...RAW_CONFIG, watchRepo: undefined});

// A minimal pull request, as returned by the GitHub REST API. Override fields per test.
const pr = (overrides = {}) => ({
  number: 100,
  title: 'Some change',
  draft: false,
  state: 'open',
  created_at: '2026-11-20T00:00:00Z',
  user: {login: 'someone', type: 'User'},
  labels: [],
  requested_reviewers: [],
  requested_teams: [],
  ...overrides,
});

// users('pq', 'helin24') -> [{login: 'pq'}, {login: 'helin24'}]
const users = (...logins) => logins.map((login) => ({login}));

test('classify: LSP signals', () => {
  assert.equal(classify(pr({labels: [{name: 'lsp'}]}), [], config), 'lsp');
  assert.equal(classify(pr({title: 'feat(lsp): migrate Outline'}), [], config), 'lsp');
  assert.equal(classify(pr({title: '[LSP] Remove legacy calls'}), [], config), 'lsp');
  // lspAuthors is empty today, so a contractor's non-LSP PR stays in default...
  assert.equal(classify(pr({user: {login: 'ranbeuer'}}), ['third_party/src/Foo.java'], config), 'default');
  // ...but listing an author still routes their PRs to lsp.
  const withAuthor = loadConfig({...RAW_CONFIG, lspAuthors: ['ranbeuer']});
  assert.equal(classify(pr({user: {login: 'ranbeuer'}}), ['third_party/src/Foo.java'], withAuthor), 'lsp');
  assert.equal(
    classify(pr(), ['third_party/src/main/java/com/jetbrains/lang/dart/ide/refactoring/DartLspRenameHandler.kt'], config),
    'lsp',
  );
  assert.equal(classify(pr(), ['third_party/src/main/java/com/jetbrains/lang/dart/lsp/Foo.java'], config), 'lsp');
});

test('classify: build lane', () => {
  assert.equal(classify(pr({user: {login: 'dependabot[bot]'}, title: 'Bump lsp4j'}), ['third_party/build.gradle.kts'], config), 'build');
  assert.equal(classify(pr({user: {login: 'flutteractionsbot'}}), ['README.md'], config), 'build');
  assert.equal(classify(pr(), ['.github/workflows/presubmit.yaml', 'gradle.properties'], config), 'build');
  assert.equal(classify(pr(), ['.github/scripts/assign-reviewers.js'], config), 'build');
  assert.equal(classify(pr(), ['third_party/tool/kokoro/build.sh', 'third_party/tool/check_verifier_baselines.sh'], config), 'build');
  assert.equal(classify(pr(), ['tool/check_ai_config.sh'], config), 'build');
});

test('classify: default', () => {
  assert.equal(classify(pr(), ['tool/baseline/261/verifier-baseline.txt'], config), 'default');
  assert.equal(classify(pr(), ['third_party/tool/baseline/253/verifier-baseline.txt'], config), 'default');
  assert.equal(classify(pr(), ['build.gradle.kts', 'third_party/src/Foo.java'], config), 'default');
  assert.equal(classify(pr({user: {login: 'reidbaker-agent'}}), ['skills_lint.yaml'], config), 'default');
  assert.equal(classify(pr({title: 'Fix lspci detection'}), [], config), 'default'); // word boundary
});

test('pickReviewer: rotates on PR number', () => {
  assert.equal(pickReviewer('default', 10, 'someone', [], config), 'pq');
  assert.equal(pickReviewer('default', 11, 'someone', [], config), 'helin24');
  assert.equal(pickReviewer('lsp', 10, 'someone', [], config), 'helin24');
  assert.equal(pickReviewer('lsp', 11, 'someone', [], config), 'helin24');
});

test('pickReviewer: excludes author and away, then substitutes, then fallback', () => {
  assert.equal(pickReviewer('default', 10, 'pq', [], config), 'helin24');
  assert.equal(pickReviewer('lsp', 10, 'helin24', [], config), 'pq');
  assert.equal(pickReviewer('default', 10, 'someone', ['pq'], config), 'helin24');
  assert.equal(pickReviewer('build', 10, 'pq', [], config), 'helin24');
  assert.equal(pickReviewer('build', 10, 'someone', ['pq'], config), 'helin24');
  assert.equal(pickReviewer('default', 10, 'someone', ['pq', 'helin24'], config), null);
});

const base = {files: [], reviews: [], timeline: [], away: [], config};

test('decide: requests one reviewer when none is requested', () => {
  const d = decide({...base, pr: pr({number: 11})});
  assert.equal(d.action, 'request');
  assert.deepEqual(d.add, ['helin24']);
});

test('decide: trims CODEOWNERS double request', () => {
  const d = decide({...base, pr: pr({number: 10, requested_reviewers: users('helin24', 'pq')})});
  assert.equal(d.action, 'trim');
  assert.deepEqual(d.add, []);
  assert.deepEqual(d.remove, ['helin24']);
});

test('decide: LSP PR trims pq and keeps helin24', () => {
  const d = decide({...base, pr: pr({number: 11, title: '[lsp] thing', requested_reviewers: users('pq', 'helin24')})});
  assert.equal(d.lane, 'lsp');
  assert.deepEqual(d.add, []);
  assert.deepEqual(d.remove, ['pq']);
});

test('decide: maintainer-authored PR (CODEOWNERS requested only the other maintainer)', () => {
  // helin authors an LSP PR: CODEOWNERS requested pq; LSP lane minus helin falls back to pq, which is already right.
  const d = decide({...base, pr: pr({user: {login: 'helin24'}, title: 'lsp: x', requested_reviewers: users('pq')})});
  assert.equal(d.action, 'none');
  // pq authors a default PR: CODEOWNERS requested helin, which is already right.
  const n = decide({...base, pr: pr({user: {login: 'pq'}, requested_reviewers: users('helin24')})});
  assert.equal(n.action, 'none');
});

test('decide: leaves manual picks, reviews, removals, drafts, teams and skip labels alone', () => {
  assert.equal(decide({...base, pr: pr({requested_reviewers: users('someone-else')})}).action, 'skip');
  assert.equal(
    decide({...base, pr: pr({requested_reviewers: users('pq', 'helin24')}), reviews: [{user: {login: 'helin24'}, state: 'COMMENTED'}]}).action,
    'skip',
  );
  assert.equal(
    decide({...base, pr: pr(), timeline: [{event: 'review_request_removed', actor: {login: 'pq', type: 'User'}}]}).action,
    'skip',
  );
  assert.equal(decide({...base, pr: pr({draft: true})}).action, 'skip');
  assert.equal(decide({...base, pr: pr({requested_teams: [{slug: 'x'}]})}).action, 'skip');
  assert.equal(decide({...base, pr: pr({labels: [{name: 'waiting for customer response'}]})}).action, 'skip');
});

test('decide: drive-by reviews and the bot\'s own removals do not block', () => {
  const d = decide({
    ...base,
    pr: pr(),
    reviews: [{user: {login: 'contributor'}, state: 'COMMENTED'}, {user: {login: 'helin24'}, state: 'PENDING'}],
    timeline: [{event: 'review_request_removed', actor: {login: 'github-actions[bot]', type: 'Bot'}}],
  });
  assert.equal(d.action, 'request');
});

test('quickSkip: decides from the PR alone when it can', () => {
  assert.equal(quickSkip(pr({draft: true}), config), 'draft');
  assert.equal(quickSkip(pr({labels: [{name: 'blocked'}]}), config), 'skip label');
  assert.equal(quickSkip(pr({requested_teams: [{slug: 'x'}]}), config), 'team review requested');
  assert.equal(quickSkip(pr({requested_reviewers: users('someone-else')}), config), 'reviewer already chosen');
  // The CODEOWNERS requests, or none at all, need the full decision.
  assert.equal(quickSkip(pr({requested_reviewers: users('pq', 'helin24')}), config), null);
  assert.equal(quickSkip(pr({user: {login: 'pq'}, requested_reviewers: users('helin24')}), config), null);
  assert.equal(quickSkip(pr(), config), null);
});

// --- run(): fail-closed and write behavior, with a fake GitHub client ---

// `freshChanges` simulates edits made between the first read and the re-check
// right before writing: {prNumber: {field: value}}.
// `opts` injects failures and extra data:
//   listErrors     errors thrown by successive PR listings (then it succeeds)
//   detailErrors   {prNumber: error} thrown while loading a PR's details
//   requestErrors  {login: error} thrown when requesting that reviewer
//   timelines      {prNumber: [events]}
//   watchRuns      workflow runs returned for the watched repo, or an error to throw
function fakeGitHub(prs, freshChanges = {}, opts = {}) {
  const calls = {request: [], remove: [], get: 0, details: 0, lists: 0, watch: 0};
  const byNumber = Object.fromEntries(prs.map((p) => [p.number, p]));
  const listErrors = [...(opts.listErrors || [])];
  const rest = {
    pulls: {
      list: 'list',
      listFiles: 'files',
      listReviews: 'reviews',
      get: async ({pull_number}) => {
        calls.get++;
        return {data: {...byNumber[pull_number], ...freshChanges[pull_number]}};
      },
      requestReviewers: async (a) => {
        const error = (opts.requestErrors || {})[a.reviewers[0]];
        if (error) throw error;
        calls.request.push(a);
      },
      removeRequestedReviewers: async (a) => calls.remove.push(a),
    },
    issues: {listEventsForTimeline: 'timeline'},
    actions: {
      listWorkflowRuns: async (a) => {
        calls.watch++;
        calls.watchArgs = a;
        if (opts.watchRuns instanceof Error) throw opts.watchRuns;
        return {data: {workflow_runs: opts.watchRuns || []}};
      },
    },
  };
  const paginate = async (fn, args) => {
    if (fn === 'list') {
      calls.lists++;
      if (listErrors.length > 0) throw listErrors.shift();
      return prs;
    }
    calls.details++; // files, reviews, or timeline
    const error = (opts.detailErrors || {})[args.pull_number];
    if (error) throw error;
    if (fn === 'timeline') return (opts.timelines || {})[args.issue_number] || [];
    return [];
  };
  return {github: {rest, paginate}, calls};
}

function fakeCore() {
  const summary = {addHeading: () => summary, addRaw: () => summary, addTable: () => summary, write: async () => {}};
  return {
    summary,
    warnings: [],
    info: () => {},
    notice: () => {},
    warning(m) { this.warnings.push(m); },
    failed: null,
    setFailed(m) { this.failed = m; },
  };
}

// An HTTP error like the ones Octokit throws.
const httpError = (status, message = `HTTP ${status}`) => Object.assign(new Error(message), {status});

const context = {repo: {owner: 'flutter', repo: 'dart-intellij-third-party'}};

test('run: unset ASSIGN_DRY_RUN means dry run (no writes)', async () => {
  const {github, calls} = fakeGitHub([pr({number: 11})]);
  await run({github, context, core: fakeCore(), config: noWatch, env: {ASSIGN_SINCE: '2026-11-01T00:00:00Z'}});
  assert.equal(calls.request.length, 0);
  assert.equal(calls.remove.length, 0);
});

test('run: no ASSIGN_SINCE means nothing happens', async () => {
  const {github, calls} = fakeGitHub([pr({number: 11})]);
  const out = await run({github, context, core: fakeCore(), config: noWatch, env: {ASSIGN_DRY_RUN: 'false'}});
  assert.equal(out.rows.length, 0);
  assert.equal(calls.request.length, 0);
});

test('run: live mode adds first, then removes; ignores PRs before ASSIGN_SINCE', async () => {
  const swapConfig = loadConfig({...RAW_CONFIG, watchRepo: undefined, lanes: {...RAW_CONFIG.lanes, lsp: ['alice']}});
  const {github, calls} = fakeGitHub([
    pr({number: 11, title: '[lsp] x', requested_reviewers: users('pq', 'helin24')}),
    pr({number: 12, created_at: '2026-10-01T00:00:00Z'}),
  ]);
  await run({github, context, core: fakeCore(), config: swapConfig, env: {ASSIGN_DRY_RUN: 'false', ASSIGN_SINCE: '2026-11-01T00:00:00Z'}});
  assert.deepEqual(calls.request.map((c) => [c.pull_number, c.reviewers]), [[11, ['alice']]]);
  assert.deepEqual(calls.remove.map((c) => c.pull_number), [11]);
});

test('run: only_pr with write works in dry run (canary)', async () => {
  const {github, calls} = fakeGitHub([pr({number: 11})]);
  await run({github, context, core: fakeCore(), config: noWatch, env: {ONLY_PR: '11', FORCE_WRITE: 'true'}});
  assert.equal(calls.request.length, 1);
});

test('run: only_pr that is not a number fails and writes nothing', async () => {
  const {github, calls} = fakeGitHub([pr({number: 11})]);
  let message = '';
  try {
    await run({github, context, core: fakeCore(), config: noWatch, env: {ONLY_PR: 'abc', FORCE_WRITE: 'true'}});
  } catch (e) {
    message = e.message;
  }
  assert.match(message, /only_pr must be a PR number/);
  assert.equal(calls.request.length, 0);
  assert.equal(calls.get, 0);
});

test('run: does not write if a team was requested since the first read', async () => {
  const {github, calls} = fakeGitHub([pr({number: 11})], {11: {requested_teams: [{slug: 'reviewers'}]}});
  const out = await run({github, context, core: fakeCore(), config: noWatch, env: {ASSIGN_DRY_RUN: 'false', ASSIGN_SINCE: '2026-11-01T00:00:00Z'}});
  assert.equal(calls.request.length, 0);
  assert.equal(out.rows[0].applied, false);
});

test('run: skips hand-picked PRs without loading their details', async () => {
  const {github, calls} = fakeGitHub([pr({number: 11, requested_reviewers: users('someone-else')})]);
  const out = await run({github, context, core: fakeCore(), config: noWatch, env: {ASSIGN_DRY_RUN: 'false', ASSIGN_SINCE: '2026-11-01T00:00:00Z'}});
  assert.equal(calls.details, 0);
  assert.equal(out.rows[0].d.reason, 'reviewer already chosen');
  assert.equal(calls.request.length, 0);
});

test('run: an invalid ASSIGN_SINCE fails instead of silently doing nothing', async () => {
  const {github, calls} = fakeGitHub([pr({number: 11})]);
  let message = '';
  try {
    await run({github, context, core: fakeCore(), config: noWatch, env: {ASSIGN_DRY_RUN: 'false', ASSIGN_SINCE: '2026-13-45'}});
  } catch (e) {
    message = e.message;
  }
  assert.match(message, /ASSIGN_SINCE must be an ISO timestamp/);
  assert.equal(calls.request.length, 0);
});

test('run: write cap stops after maxWritesPerRun', async () => {
  const many = Array.from({length: 8}, (_, i) => pr({number: 20 + i}));
  const {github, calls} = fakeGitHub(many);
  const core = fakeCore();
  await run({github, context, core, config: noWatch, env: {ASSIGN_DRY_RUN: 'false', ASSIGN_SINCE: '2026-11-01T00:00:00Z'}});
  assert.equal(calls.request.length, config.maxWritesPerRun);
  assert.match(core.failed, /write cap/);
});

// --- run(): resilience and health checks ---

const LIVE = {ASSIGN_DRY_RUN: 'false', ASSIGN_SINCE: '2026-11-01T00:00:00Z'};
const NOW = Date.parse('2026-12-20T12:00:00Z');
const hoursAgo = (h) => new Date(NOW - h * 3600e3).toISOString();
const noSleep = async () => {};

test('isTransient: 5xx and network errors are transient; 4xx are not', () => {
  assert.equal(isTransient(httpError(503)), true);
  assert.equal(isTransient(httpError(502)), true);
  assert.equal(isTransient(Object.assign(new Error('read ECONNRESET'), {code: 'ECONNRESET'})), true);
  assert.equal(isTransient(httpError(403)), false);
  assert.equal(isTransient(httpError(404)), false);
  assert.equal(isTransient(httpError(422)), false);
  assert.equal(isTransient(new Error('TypeError: x is undefined')), false);
});

test('run: a 5xx on one PR is a warning, not a failure, and other PRs still get reviewers', async () => {
  const {github, calls} = fakeGitHub([pr({number: 11, created_at: hoursAgo(1)}), pr({number: 12, created_at: hoursAgo(1)})], {}, {
    detailErrors: {11: httpError(503, 'Service Unavailable')},
  });
  const core = fakeCore();
  const out = await run({github, context, core, config: noWatch, env: LIVE, now: NOW, sleep: noSleep});
  assert.equal(core.failed, null);
  assert.match(core.warnings.join('\n'), /#11: transient GitHub error \(503\)/);
  assert.deepEqual(calls.request.map((c) => c.pull_number), [12]);
  assert.equal(out.rows.find((r) => r.pr.number === 11).transient, true);
});

test('run: listing PRs waits out a short outage', async () => {
  const {github, calls} = fakeGitHub([pr({number: 11})], {}, {listErrors: [httpError(503)]});
  const waits = [];
  const core = fakeCore();
  await run({github, context, core, config: noWatch, env: LIVE, now: NOW, sleep: async (ms) => waits.push(ms)});
  assert.equal(calls.lists, 2);
  assert.deepEqual(waits, [30000]);
  assert.equal(core.failed, null);
  assert.equal(calls.request.length, 1);
});

test('run: listing PRs fails the run if GitHub stays down', async () => {
  const {github, calls} = fakeGitHub([pr({number: 11})], {}, {listErrors: [httpError(503), httpError(503), httpError(503)]});
  const waits = [];
  await assert.rejects(
    run({github, context, core: fakeCore(), config: noWatch, env: LIVE, now: NOW, sleep: async (ms) => waits.push(ms)}),
    /HTTP 503/,
  );
  assert.equal(calls.lists, 3);
  assert.deepEqual(waits, [30000, 60000]);
  assert.equal(calls.request.length, 0);
});

test('run: a non-transient listing error fails right away', async () => {
  const {github, calls} = fakeGitHub([pr({number: 11})], {}, {listErrors: [httpError(403, 'Resource not accessible by integration')]});
  const waits = [];
  await assert.rejects(
    run({github, context, core: fakeCore(), config: noWatch, env: LIVE, now: NOW, sleep: async (ms) => waits.push(ms)}),
    /Resource not accessible/,
  );
  assert.equal(calls.lists, 1);
  assert.deepEqual(waits, []);
});

test('run: a reviewer who lost access is named in a warning and someone else is picked', async () => {
  const notCollaborator = httpError(422, 'Reviews may only be requested from collaborators. One or more of the users or teams you specified is not a collaborator of the repo.');
  // PR 11 in the default lane rotates to helin24 first.
  const {github, calls} = fakeGitHub([pr({number: 11, created_at: hoursAgo(1)})], {}, {requestErrors: {helin24: notCollaborator}});
  const core = fakeCore();
  await run({github, context, core, config: noWatch, env: LIVE, now: NOW, sleep: noSleep});
  assert.equal(core.failed, null);
  assert.match(core.warnings.join('\n'), /"helin24" is in \.github\/assign-reviewers\.yml but can't be requested/);
  assert.deepEqual(calls.request.map((c) => c.reviewers), [['pq']]);
});

test('run: if nobody left in the config can be requested, the run fails', async () => {
  const notCollaborator = httpError(422, 'not a collaborator of the repo');
  const {github, calls} = fakeGitHub([pr({number: 11, created_at: hoursAgo(1)})], {}, {requestErrors: {helin24: notCollaborator, pq: notCollaborator}});
  const core = fakeCore();
  await run({github, context, core, config: noWatch, env: LIVE, now: NOW, sleep: noSleep});
  assert.match(core.failed, /#11: no available reviewer/);
  assert.equal(calls.request.length, 0);
});

test('run: other 422s are still errors', async () => {
  const {github} = fakeGitHub([pr({number: 11, created_at: hoursAgo(1)})], {}, {requestErrors: {helin24: httpError(422, 'Validation Failed')}});
  const core = fakeCore();
  await run({github, context, core, config: noWatch, env: LIVE, now: NOW, sleep: noSleep});
  assert.match(core.failed, /#11: Validation Failed/);
});

test('run: a PR waiting longer than staleAfterHours without a reviewer fails the run', async () => {
  const {github} = fakeGitHub([pr({number: 11, created_at: hoursAgo(3)}), pr({number: 12, created_at: hoursAgo(1)})], {}, {
    detailErrors: {11: httpError(503), 12: httpError(503)},
  });
  const core = fakeCore();
  await run({github, context, core, config: noWatch, env: LIVE, now: NOW, sleep: noSleep});
  assert.match(core.failed, /No reviewer for more than 2h: #11 /);
  assert.doesNotMatch(core.failed, /#12/);
});

test('run: waiting time starts when a draft was marked ready, not when it was opened', async () => {
  const ready = [{event: 'ready_for_review', created_at: hoursAgo(0.5)}];
  assert.equal(waitingSince(pr({created_at: hoursAgo(10)}), ready), hoursAgo(0.5));
  assert.equal(waitingSince(pr({created_at: hoursAgo(10)}), []), hoursAgo(10));

  // Opened 10h ago as a draft, readied 30 minutes ago, then a write fails transiently.
  const {github} = fakeGitHub([pr({number: 11, created_at: hoursAgo(10)})], {}, {
    timelines: {11: ready},
    requestErrors: {helin24: httpError(502)},
  });
  const core = fakeCore();
  await run({github, context, core, config: noWatch, env: LIVE, now: NOW, sleep: noSleep});
  assert.equal(core.failed, null);
});

test('run: the overdue check is skipped in dry runs and single-PR tests', async () => {
  const old = [pr({number: 11, created_at: hoursAgo(5)})];
  const dry = fakeCore();
  await run({github: fakeGitHub(old).github, context, core: dry, config: noWatch, env: {ASSIGN_SINCE: LIVE.ASSIGN_SINCE}, now: NOW, sleep: noSleep});
  assert.equal(dry.failed, null);
  const canary = fakeCore();
  const opts = {requestErrors: {helin24: httpError(503)}};
  await run({github: fakeGitHub(old, {}, opts).github, context, core: canary, config: noWatch, env: {ONLY_PR: '11', FORCE_WRITE: 'true'}, now: NOW, sleep: noSleep});
  assert.equal(canary.failed, null);
});

test('run: fails if the watched repo\'s workflow has stopped running', async () => {
  const quiet = fakeGitHub([], {}, {watchRuns: [{created_at: hoursAgo(3), conclusion: 'success'}]});
  const core = fakeCore();
  await run({github: quiet.github, context, core, config, env: LIVE, now: NOW, sleep: noSleep});
  assert.match(core.failed, /flutter\/dart-intellij-third-party: assign-reviewers\.yaml hasn't run since/);
  assert.deepEqual(quiet.calls.watchArgs, {owner: 'flutter', repo: 'dart-intellij-third-party', workflow_id: 'assign-reviewers.yaml', per_page: 1});

  // A recent run, even a failing one, means it's alive (failures alert on their own).
  const alive = fakeGitHub([], {}, {watchRuns: [{created_at: hoursAgo(0.3), conclusion: 'failure'}]});
  const ok = fakeCore();
  await run({github: alive.github, context, core: ok, config, env: LIVE, now: NOW, sleep: noSleep});
  assert.equal(ok.failed, null);
});

test('run: watched-repo check fails on 404, warns on other errors, and skips single-PR tests', async () => {
  const gone = fakeCore();
  await run({github: fakeGitHub([], {}, {watchRuns: httpError(404)}).github, context, core: gone, config, env: LIVE, now: NOW, sleep: noSleep});
  assert.match(gone.failed, /not found; was it removed or renamed/);

  const flaky = fakeCore();
  await run({github: fakeGitHub([], {}, {watchRuns: httpError(503)}).github, context, core: flaky, config, env: LIVE, now: NOW, sleep: noSleep});
  assert.equal(flaky.failed, null);
  assert.match(flaky.warnings.join('\n'), /Couldn't check flutter\/dart-intellij-third-party/);

  const single = fakeGitHub([pr({number: 11})], {}, {watchRuns: [{created_at: hoursAgo(9)}]});
  const canary = fakeCore();
  await run({github: single.github, context, core: canary, config, env: {ONLY_PR: '11'}, now: NOW, sleep: noSleep});
  assert.equal(single.calls.watch, 0);
  assert.equal(canary.failed, null);
});

// --- config file ---

test('loadConfig validates the health-check settings', () => {
  assert.equal(loadConfig({...RAW_CONFIG, staleAfterHours: undefined}).staleAfterHours, 2);
  assert.equal(loadConfig({...RAW_CONFIG, watchRepo: undefined}).watchRepo, null);
  assert.throws(() => loadConfig({...RAW_CONFIG, staleAfterHours: 0}), /staleAfterHours must be a positive number/);
  assert.throws(() => loadConfig({...RAW_CONFIG, watchRepo: 'flutter-intellij'}), /watchRepo must be "owner\/repo"/);
});

test('loadConfig rejects a malformed config with a clear message', () => {
  let message = '';
  try {
    loadConfig({lanes: {lsp: ['helin24']}, maxWritesPerRun: 0});
  } catch (e) {
    message = e.message;
  }
  assert.match(message, /lanes\.build must be a list of strings/);
  assert.match(message, /maxWritesPerRun/);
});

test('the checked-in .github/assign-reviewers.yml loads and matches the test config', (t) => {
  let json;
  try {
    const {execFileSync} = require('node:child_process');
    const path = require('node:path');
    const file = path.join(__dirname, '..', 'assign-reviewers.yml');
    json = execFileSync('yq', ['-o=json', '.', file], {encoding: 'utf8'});
  } catch (e) {
    t.skip('yq is not installed');
    return;
  }
  const fromFile = loadConfig(JSON.parse(json));
  assert.deepEqual(fromFile.lanes, config.lanes);
  assert.deepEqual(fromFile.substitutes, config.substitutes);
  assert.equal(fromFile.lspPathPattern.source, config.lspPathPattern.source);
  assert.equal(fromFile.buildPathPattern.source, config.buildPathPattern.source);
  assert.equal(fromFile.staleAfterHours, config.staleAfterHours);
  assert.equal(fromFile.watchRepo, config.watchRepo);
});
