# Test & coverage reports

The GitLab Pages pipeline publishes the reports from the latest run of the default branch next to
these docs:

- <a href="tests/index.html">Unit test report</a>: every test class and its results.
- <a href="coverage/index.html">Coverage report (Kover)</a>: line and branch coverage by package
  and class.

These links only work on the published site. Locally, generate the reports with:

```sh
./gradlew :app:testDebugUnitTest :app:koverHtmlReportDebug
# app/build/reports/tests/testDebugUnitTest/index.html
# app/build/reports/kover/htmlDebug/index.html
```

See [Testing](../developer/testing.md) for what the tests cover.
