<!--* freshness: { reviewed: '2026-11-30' } *-->
# tool

## Overview
Root tooling directory for flutter-intellij. Contains grind tasks and other shell utilities for CI, deployment, and testing.

## Interface
- [`check_agent_skills.sh`](check_agent_skills.sh): Checks that the skills in `.agents/skills` are listed in the root `README.md` (presubmit).
- [`check_ai_config.sh`](check_ai_config.sh): Validates `.aiexclude` against `.gemini/config.yaml` (presubmit).
- [`check_verifier_baselines.sh`](check_verifier_baselines.sh): Compares plugin-verifier reports against the per-IDE baselines in `baseline/` (`check` mode, the default) or rewrites the baselines (`update` mode).
- [`github.sh`](github.sh): GitHub Actions presubmit driver. The `BOT` env var selects the job (`DART_BOT`, `CHECK_BOT`, `UNIT_TEST_BOT`, `VERIFY_BOT`, `INTEGRATION_BOT`). It provisions Flutter only for `DART_BOT`, `CHECK_BOT`, and `INTEGRATION_BOT`, and runs `dart pub get` only for `DART_BOT` and `CHECK_BOT`.
- [`check_urls.dart`](check_urls.dart): Checks that the URLs in `FlutterBundle.properties` (entries whose key ends in `url`), `CONTRIBUTING.md`, `README.md`, and `CODE_OF_CONDUCT.md` are live. Run `dart tool/check_urls.dart` from the repository root. It requests each URL up to three times, and fails on a `broken` one (a 4xx other than 408/425/429, a host with no DNS entry, or a malformed URL). A URL that stays `unreachable` (timeouts, connection errors, 408/425/429/5xx) is only a warning unless `--strict` is passed. `--base=<git ref>` checks only the URLs added since that ref.
- [`grind.dart`](grind.dart): Defines the `main` entrypoint and one grinder task: `lintSkills` (`lint-skills`, runs `skills_lint` with `skills_lint.yaml`).
- [`provision_flutter.sh`](provision_flutter.sh): Downloads the pinned Flutter SDK to `../flutter` if it is missing. `FLUTTER_VERSION` is bumped by `.github/workflows/update_flutter.yaml`. Callers: `github.sh` (`DART_BOT`, `CHECK_BOT`, `INTEGRATION_BOT`) and `setup_flutter` in [`kokoro/setup.sh`](kokoro/setup.sh) (Kokoro `test.sh` only). Building the plugin does not need it; see [When you need a Dart or Flutter SDK](../CONTRIBUTING.md#when-you-need-a-dart-or-flutter-sdk).
- [`skills_lint.yaml`](skills_lint.yaml): `skills_lint` config. Paths resolve relative to this file, so `../.agents/skills` needs `skills_lint` >=0.5.2.
- [`update_baselines.sh`](update_baselines.sh): Runs the plugin verifier and refreshes `baseline/` through `check_verifier_baselines.sh update`.
- [`validate_skills.sh`](validate_skills.sh): Runs `dart pub get` and then `skills_lint` from the repo root (presubmit).

## Subdirectories & Boundaries
- `baseline`: Per-IDE-branch plugin-verifier baselines (e.g. [`baseline/261/verifier-baseline.txt`](baseline/261/verifier-baseline.txt)), read by `check_verifier_baselines.sh` and written by `update_baselines.sh`.
- `kokoro`: [./kokoro/ABOUT.md](./kokoro/ABOUT.md) - Continuous integration and deployment scripts for Kokoro environments.
- `plugin`: [./plugin/ABOUT.md](./plugin/ABOUT.md) - The `plugin` Dart CLI for linting, live-template generation, and dev-channel deployment.
- `test`: Tests for the root tool scripts ([`test/check_urls_test.dart`](test/check_urls_test.dart)).

## Invariants
- Scripts and grind tasks in this directory are executed from either the repository root or the tool directory.
- Tool packages use standalone Dart CLI packages (such as `args` and `grinder`) rather than Flutter framework dependencies.
- URL liveness never gates an unrelated change: the presubmit bots don't run `check_urls.dart`. [`check_urls.yaml`](../.github/workflows/check_urls.yaml) runs it weekly on every URL (`--strict`, opening an issue on failure) and, on pull requests that touch a checked file, only on the URLs the change adds (`--base`).
- `check_urls.dart`, `grind.dart`, `validate_skills.sh`, and the `plugin` tool need a Dart SDK. Only Flutter-dependent tasks (integration tests, manual testing) need a Flutter SDK; `./gradlew buildPlugin`, `test`, and `verifyPlugin` need neither.

## Side Effects
- Makes network requests (e.g., `check_urls.dart` makes HTTP GET requests)
- Executes external processes and commands (bash scripts, git grep, gradle scripts, jar, curl)
- Mutates the filesystem (creates directories, renames files, copies resources)
- Uploads the plugin ZIP to JetBrains Marketplace via curl

## Verification
- Root tool scripts: `dart test tool/test` (run by `DART_BOT`). Plugin tool: `(cd tool/plugin; dart test)`.
- Skills: `dart tool/grind.dart lint-skills` (or `./tool/validate_skills.sh`).
