// Copyright 2026 The Chromium Authors. All rights reserved.
// Use of this source code is governed by a BSD-style license that can be
// found in the LICENSE file.

/// Checks that the URLs in the plugin's resource bundle and top-level docs
/// are live.
///
/// Usage, from the repository root:
///
///     dart tool/check_urls.dart [--base=<git ref>] [--strict]
///
/// Each URL is requested up to three times, and ends up as one of:
///
/// - **ok**: the server answered with a status below 400.
/// - **broken**: the server rejected it (a 4xx other than 408, 425 and 429),
///   its host has no DNS entry, or it is malformed. This always fails.
/// - **unreachable**: every attempt hit an error that is usually temporary (a
///   timeout, a connection error, or a 408, 425, 429 or 5xx response). This
///   is only a warning, unless `--strict` is passed: a site that is down
///   shouldn't fail an unrelated change.
library;

import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:args/args.dart';
import 'package:http/http.dart' as http;

/// The properties file whose `*url` entries are checked.
const bundlePath = 'src/io/flutter/FlutterBundle.properties';

/// The files whose URLs are checked: the bundle and the top-level docs.
const checkedPaths = [
  bundlePath,
  'CONTRIBUTING.md',
  'README.md',
  'CODE_OF_CONDUCT.md',
  '.github/scripts/README.md',
];

/// Hosts that are never checked.
///
/// Add a host here if its links always work in a browser but it rejects or
/// throttles automated requests.
const skippedHosts = {
  // Badge images, not documentation links. The service times out often.
  'img.shields.io',
};

/// How long to wait before each retry. (So a URL gets three attempts.)
const retryDelays = [Duration(seconds: 2), Duration(seconds: 5)];

enum UrlStatus { ok, broken, unreachable }

Future<void> main(List<String> args) async {
  var parser = ArgParser()
    ..addOption(
      'base',
      valueHelp: 'git ref',
      help: 'Only check the URLs added since this revision.',
    )
    ..addFlag(
      'strict',
      negatable: false,
      help: 'Also fail on URLs that stay unreachable.',
    );
  ArgResults options;
  try {
    options = parser.parse(args);
    if (options.rest.isNotEmpty) {
      throw FormatException('Unexpected argument "${options.rest.first}".');
    }
  } on FormatException catch (e) {
    stderr.writeln('${e.message}\n\n'
        'Usage: dart tool/check_urls.dart [options]\n${parser.usage}');
    exit(64);
  }
  var base = options['base'] as String?;
  var strict = options['strict'] as bool;

  // A missing file would be skipped, so the check would pass without checking
  // it: the wrong directory, or a file that moved.
  var missing = checkedPaths.where((path) => !File(path).existsSync());
  if (missing.isNotEmpty) {
    stderr.writeln('Checked file(s) not found: ${missing.join(', ')}\n'
        'Run this from the repository root. If a file moved, update '
        'checkedPaths in tool/check_urls.dart.');
    exit(1);
  }

  // Each URL, with the first checked file that contains it.
  var urls = collectUrls((path) => File(path).readAsStringSync());
  if (base != null) {
    var known = collectUrls((path) => readFileAt(base, path));
    urls.removeWhere((url, _) => known.containsKey(url));
    print('${urls.length} URL(s) added since $base');
  }

  var problems = <String>[];
  var failed = false;
  var client = http.Client();
  for (var MapEntry(key: url, value: path) in urls.entries) {
    if (skippedHosts.contains(Uri.tryParse(url)?.host)) continue;
    print('checking: $url');
    var (status, reason) = await checkUrl(client, url);
    if (status == UrlStatus.ok) continue;
    problems.add('`$url` in `$path`: ${status.name} ($reason)');
    if (status == UrlStatus.broken || strict) failed = true;
  }
  client.close();

  if (problems.isEmpty) {
    print('OK!');
    exit(0);
  }
  print('\n${problems.join('\n')}\n');
  // Shown on the summary page of a GitHub Actions run.
  if (Platform.environment['GITHUB_STEP_SUMMARY'] case var summary?
      when summary.isNotEmpty) {
    File(summary).writeAsStringSync(
      problems.map((problem) => '- $problem\n').join(),
      mode: FileMode.append,
    );
  }
  if (failed) {
    print('Fix or remove broken links. An unreachable site may only be down: '
        'try again later.\nIf a link always works in a browser but fails '
        'here, add its host to skippedHosts in tool/check_urls.dart.');
    exit(1);
  }
  // An annotation on a GitHub Actions run.
  print('::warning title=Unreachable URLs::${problems.length} URL(s) could '
      'not be reached, so they were not verified. See the list above.');
  exit(0);
}

/// Returns the contents of the file at [path] in the git revision [ref], or
/// `null` if that revision doesn't have the file.
String? readFileAt(String ref, String path) {
  var commit = Process.runSync(
    'git',
    ['rev-parse', '--verify', '--quiet', '$ref^{commit}'],
  );
  if (commit.exitCode != 0) {
    stderr.writeln("Can't resolve --base=$ref to a commit.");
    exit(1);
  }
  var show = Process.runSync(
    'git',
    ['show', '${(commit.stdout as String).trim()}:$path'],
    stdoutEncoding: utf8,
  );
  return show.exitCode == 0 ? show.stdout as String : null;
}

/// Returns the URLs to check in the [checkedPaths], each with the first file
/// that contains it.
///
/// [read] returns the contents of a file, or `null` if it doesn't exist.
Map<String, String> collectUrls(String? Function(String path) read) {
  var urls = <String, String>{};
  for (var path in checkedPaths) {
    var content = read(path);
    if (content == null) continue;
    for (var url in extractUrls(path, content)) {
      urls.putIfAbsent(url, () => path);
    }
  }
  return urls;
}

/// Returns the URLs to check in [content], the contents of the file at [path].
Set<String> extractUrls(String path, String content) =>
    path == bundlePath ? _bundleUrls(content) : _docUrls(content);

/// Returns the values of the entries whose key ends in `url`.
Set<String> _bundleUrls(String content) {
  var urls = <String>{};
  for (var line in content.split('\n')) {
    var trimmed = line.trim();
    if (trimmed.isEmpty || trimmed.startsWith('#') || trimmed.startsWith('!')) {
      continue;
    }
    var eqIndex = trimmed.indexOf('=');
    if (eqIndex == -1) continue;
    var key = trimmed.substring(0, eqIndex).trim();
    if (!key.toLowerCase().endsWith('url')) continue;
    var url = trimmed.substring(eqIndex + 1).trim();
    if (url.isNotEmpty) urls.add(url);
  }
  return urls;
}

final _urlRegex = RegExp(r'https?://[^\s\)\]\>\"`]+');

/// Returns the `http(s)` URLs in a markdown document.
Set<String> _docUrls(String content) {
  var urls = <String>{};
  for (var match in _urlRegex.allMatches(content)) {
    var url = match.group(0)!;
    while (url.endsWith('.') ||
        url.endsWith(',') ||
        url.endsWith(';') ||
        url.endsWith(':')) {
      url = url.substring(0, url.length - 1);
    }
    // Skip placeholders such as `https://<host>/` and local servers.
    if (url.contains('<') || url.contains('localhost')) continue;
    urls.add(url);
  }
  return urls;
}

/// Requests [url], retrying errors that are usually temporary, and returns its
/// status and a short reason (e.g. `HTTP 404`).
///
/// See the library comment for what each status means.
Future<(UrlStatus, String)> checkUrl(
  http.Client client,
  String url, {
  Duration timeout = const Duration(seconds: 15),
  Future<void> Function(Duration)? delay,
}) async {
  var uri = Uri.tryParse(url);
  if (uri == null ||
      !const {'http', 'https'}.contains(uri.scheme) ||
      uri.host.isEmpty) {
    return (UrlStatus.broken, 'invalid URL');
  }

  var reason = '';
  var hostNotFound = false;
  for (var wait in [Duration.zero, ...retryDelays]) {
    if (wait > Duration.zero) {
      print('  $reason; retrying in ${wait.inSeconds}s');
      await (delay ?? Future<void>.delayed)(wait);
    }
    hostNotFound = false;
    try {
      var response = await client.get(
        uri,
        headers: {'User-Agent': 'Mozilla/5.0 (flutter-intellij CI link check)'},
      ).timeout(timeout);
      var code = response.statusCode;
      if (code < 400) return (UrlStatus.ok, 'HTTP $code');
      reason = 'HTTP $code';
      var temporary = code == 408 || code == 425 || code == 429 || code >= 500;
      if (!temporary) return (UrlStatus.broken, reason);
    } on TimeoutException {
      reason = 'timed out';
    } catch (e) {
      print('  $e');
      reason = 'request failed';
      // `getaddrinfo` says that the name has no address: EAI_NONAME (-2) or
      // EAI_NODATA (-5) on Linux, where CI runs. Other lookup errors, such as
      // EAI_AGAIN, are temporary.
      hostNotFound =
          e is SocketException && const {-2, -5}.contains(e.osError?.errorCode);
    }
  }
  // A host that still has no DNS entry is a wrong link, not an outage.
  return hostNotFound
      ? (UrlStatus.broken, 'host not found')
      : (UrlStatus.unreachable, reason);
}
