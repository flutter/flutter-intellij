# Reviewer assignment

`.github/workflows/assign-reviewers.yaml` runs every 20 minutes and requests **one** reviewer per open PR. While `.github/CODEOWNERS` still has `* @helin24 @pq`, the workflow trims those double requests down to one; once that rule is removed, the workflow's pick is the only automatic request.

This is the same workflow as in [flutter/dart-intellij-third-party](https://github.com/flutter/dart-intellij-third-party/tree/main/.github/scripts). Keep `assign-reviewers.js` identical in both repos, and its tests identical apart from the `watchRepo` value they mirror (each repo watches the other). Other per-repo differences belong in `.github/assign-reviewers.yml`.

- **Who reviews what** (lanes, substitutes, paths, bot authors) is in **`.github/assign-reviewers.yml`**. Edit that file to change assignments; the code doesn't need to change.
- The logic is in `assign-reviewers.js`, and the tests are in `assign-reviewers.test.js`.

## Lanes (defaults in `.github/assign-reviewers.yml`)

| Lane | Matches | Reviewers |
|---|---|---|
| `lsp` | `lsp` label; "lsp" in the title; LSP paths; authors in `lspAuthors` (none today) | helin24 |
| `build` | `dependabot` and `flutteractionsbot` PRs; PRs that only touch build files (Gradle, `gradle/`, `kokoro/`, `tool/` and `third_party/tool/` except baselines, `.github/`) | pq (helin24 substitutes) |
| `default` | Everything else, including other bot or agent authors | pq, helin24 |

Within a lane, the pick rotates on PR number (`pool[number % pool.length]`), after removing the author and anyone away. If the lane is empty, the pick falls back to the lane's substitutes, then to {pq, helin24}.

## When it does nothing
The workflow leaves a PR alone when any of these is true:
- it's a draft;
- it has a `blocked` or `waiting for customer response` label;
- a team was requested;
- a maintainer has already reviewed it;
- a person removed a review request;
- its reviewers were picked by hand (anything other than the `CODEOWNERS` pair).

## Changing the config
Edit `.github/assign-reviewers.yml` in a PR; it's in the build lane, so pq reviews it. If the file is malformed, the run fails with a message naming the bad key. The workflow converts it to JSON with `yq`, which is preinstalled on GitHub's Ubuntu runners. The test suite also checks the real file when `yq` is installed locally.

## Settings (repo variables)
| Variable | Meaning |
|---|---|
| `ASSIGN_DRY_RUN` | `false` = live. Anything else, or unset, = dry run: decisions are logged in the job summary only |
| `ASSIGN_SINCE` | ISO timestamp. Only PRs created at or after it are touched. Unset = do nothing |
| `REVIEWERS_AWAY` | Comma-separated logins to skip while someone is out, e.g. `pq`. Set it in **both** repos |

## Testing on one PR
Actions → *Assign reviewers* → *Run workflow*. Set `only_pr` to a PR number, and tick `write` to apply the change even in dry run.

## Kill switch and rollback
1. Set `ASSIGN_DRY_RUN` to anything other than `false` (takes effect immediately), or run `gh workflow disable assign-reviewers.yaml`.
2. If `.github/CODEOWNERS` no longer has `* @helin24 @pq`, add it back to restore automatic requests. Without it, new PRs get no automatic reviewer while the workflow is off.

## Run the tests
The presubmit job `assign-reviewers-tests` runs these on every PR. To run them locally:
```
node --test .github/scripts/*.test.js
```

## Failures and warnings
The workflow runs every 20 minutes, so a GitHub hiccup in one run is fixed by the next. Problems that are likely to clear up on their own are warnings; problems that need a person are failures.

**Warnings** (the run still passes):
- A GitHub server error (5xx) or network error while handling one PR. The next run tries that PR again.
- A reviewer in `.github/assign-reviewers.yml` can't be requested because they aren't a collaborator anymore. The run picks someone else and names the login in the warning; remove them from the config (or add them to `REVIEWERS_AWAY`).

**Failures** (red X; GitHub emails whoever last edited the `cron` line):
- Listing open PRs still fails after waiting out a short outage (about 1.5 minutes of extra retries).
- A PR that needs a reviewer has gone more than `staleAfterHours` (2) hours without one. This catches problems that only show up as warnings in each run, and runs that pass without doing their job.
- The same workflow in `watchRepo` (the other plugin repo) hasn't run for `staleAfterHours`, so a workflow that stops entirely (disabled, deleted, or broken) gets noticed by its twin.
- Any other API error (for example a 401, 403, or 404), a PR with no available reviewer, an invalid `only_pr` or `ASSIGN_SINCE`, or more than 5 PRs changing in one run.

The overdue-PR check only runs on live scheduled runs (dry runs never request anyone). The `watchRepo` check runs on every scheduled run. Neither runs for `only_pr` tests.
