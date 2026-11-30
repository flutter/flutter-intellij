// Copyright 2026 The Chromium Authors. All rights reserved.
// Use of this source code is governed by a BSD-style license that can be
// found in the LICENSE file.

import 'dart:async';
import 'dart:io';

import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:test/test.dart';

import '../check_urls.dart';

void main() {
  group('extractUrls', () {
    test('markdown: stops at delimiters and strips trailing punctuation', () {
      var urls = extractUrls('README.md', '''
See [the docs](https://example.com/docs), <https://example.com/a>,
[![badge](https://example.com/badge.svg)](http://example.com/target)
`https://example.com/b` "https://example.com/c" https://example.com/d.
https://example.com/e, https://example.com/f; https://example.com/g:
''');
      expect(urls, {
        'https://example.com/docs',
        'https://example.com/a',
        'https://example.com/badge.svg',
        'http://example.com/target',
        'https://example.com/b',
        'https://example.com/c',
        'https://example.com/d',
        'https://example.com/e',
        'https://example.com/f',
        'https://example.com/g',
      });
    });

    test('markdown: skips placeholders and localhost', () {
      var urls = extractUrls('CONTRIBUTING.md', '''
http://localhost:8080/ https://example.com/<id>/x https://example.com/ok
''');
      expect(urls, {'https://example.com/ok'});
    });

    test('bundle: only entries whose key ends in url', () {
      var urls = extractUrls(bundlePath, '''
# comment.url=https://example.com/hash-comment
! comment.url=https://example.com/bang-comment
flutter.docs.url=https://example.com/docs
flutter.Install.URL = https://example.com/install?a=b\r
flutter.url.message=See https://example.com/message
empty.url=
''');
      expect(urls, {
        'https://example.com/docs',
        'https://example.com/install?a=b',
      });
    });
  });

  group('collectUrls', () {
    test('maps each URL to the first file that has it', () {
      var urls = collectUrls(
        (path) => switch (path) {
          'CONTRIBUTING.md' => 'https://example.com/a https://example.com/b',
          'README.md' => 'https://example.com/b https://example.com/c',
          _ => null, // A file that doesn't exist.
        },
      );
      expect(urls, {
        'https://example.com/a': 'CONTRIBUTING.md',
        'https://example.com/b': 'CONTRIBUTING.md',
        'https://example.com/c': 'README.md',
      });
    });

    test('checks the files that the pull request workflow triggers on', () {
      // Tests run from the repository root or from the tool directory.
      var file = File('.github/workflows/check_urls.yaml');
      if (!file.existsSync()) {
        file = File('../.github/workflows/check_urls.yaml');
      }
      var workflow = file.readAsStringSync();
      for (var path in checkedPaths) {
        expect(workflow, contains("- '$path'"), reason: path);
      }
    });
  });

  group('checkUrl', () {
    late List<Duration> delays;
    late int requests;
    late Map<String, String> headers;

    /// Checks a URL against a server that answers each request with the next
    /// of [responses] (the last one repeats): a status code, a [Completer]
    /// (a response that never arrives), or something to throw.
    Future<(UrlStatus, String)> check(
      List<Object> responses, {
      String url = 'https://example.com/page',
    }) {
      delays = [];
      requests = 0;
      var client = MockClient((request) async {
        headers = request.headers;
        var response = responses[
            requests < responses.length ? requests : responses.length - 1];
        requests++;
        return switch (response) {
          int code => http.Response('', code),
          Completer<http.Response> never => await never.future,
          _ => throw response,
        };
      });
      return checkUrl(
        client,
        url,
        timeout: const Duration(milliseconds: 20),
        delay: (duration) async => delays.add(duration),
      );
    }

    /// A failed DNS lookup, with a `getaddrinfo` error code.
    SocketException lookupFailure(int code) =>
        SocketException('Failed host lookup', osError: OSError('', code));

    test('a status below 400 is ok', () async {
      for (var code in [200, 204, 304]) {
        expect(await check([code]), (UrlStatus.ok, 'HTTP $code'));
        expect(requests, 1);
      }
      expect(headers['User-Agent'], contains('flutter-intellij'));
    });

    test('a 4xx is broken, and is not retried', () async {
      for (var code in [400, 401, 403, 404, 405, 410]) {
        expect(await check([code]), (UrlStatus.broken, 'HTTP $code'));
        expect(requests, 1);
      }
    });

    test('a temporary error is retried', () async {
      for (var code in [408, 425, 429, 500, 502, 503, 504]) {
        expect(await check([code, 200]), (UrlStatus.ok, 'HTTP 200'));
        expect(requests, 2);
        expect(delays, [const Duration(seconds: 2)]);
      }
      expect(await check([503, 404]), (UrlStatus.broken, 'HTTP 404'));
    });

    test('a temporary error on every attempt is unreachable', () async {
      expect(await check([503]), (UrlStatus.unreachable, 'HTTP 503'));
      expect(requests, 3);
      expect(delays, retryDelays);

      expect(
        await check([Completer<http.Response>()]),
        (UrlStatus.unreachable, 'timed out'),
      );
      expect(requests, 3);

      expect(
        await check([http.ClientException('Connection reset by peer')]),
        (UrlStatus.unreachable, 'request failed'),
      );
      expect(requests, 3);
    });

    test('a host with no DNS entry is broken', () async {
      for (var code in [-2, -5]) {
        expect(
          await check([lookupFailure(code)]),
          (UrlStatus.broken, 'host not found'),
        );
        expect(requests, 3);
      }
      // Only if the last attempt says so.
      expect(
        await check([lookupFailure(-2), lookupFailure(-2), 503]),
        (UrlStatus.unreachable, 'HTTP 503'),
      );
    });

    test('a temporary DNS failure is unreachable', () async {
      // EAI_AGAIN: the resolver itself can't be reached.
      expect(
        await check([lookupFailure(-3)]),
        (UrlStatus.unreachable, 'request failed'),
      );
    });

    test('an error from the HTTP client is unreachable', () async {
      // dart:io throws an ArgumentError for a port above 65535, or for a
      // redirect to a URL that isn't http(s).
      expect(
        await check([ArgumentError('Invalid port 99999')]),
        (UrlStatus.unreachable, 'request failed'),
      );
    });

    test('a malformed URL is broken, without a request', () async {
      for (var url in ['not a url', 'ftp://example.com/x', 'https:///path']) {
        expect(
          await check([200], url: url),
          (UrlStatus.broken, 'invalid URL'),
          reason: url,
        );
        expect(requests, 0);
      }
    });
  });
}
