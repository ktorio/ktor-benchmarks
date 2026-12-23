# Allocation Benchmark

> CI: [Ktor Allocation Tests](https://ktor.teamcity.com/buildConfiguration/Ktor_AllocationTests).

Measures instrumented allocations per HTTP request and compares them with saved baselines to detect regressions.
Instrumentation can affect JVM optimizations, so allocation changes measured here may differ from production.

## Run tests

Run commands from `allocation-benchmark/`. The project uses a JDK 21 toolchain.

| Gradle task | Runs |
|---|---|
| `test` | Utility tests, without the allocation agent |
| `clientTests` | Client engine and plugin allocation tests |
| `serverTests` | Server allocation tests |
| `allocationTests` | Both allocation suites |

### Select baseline

Tests have several baselines, matching the main repository branches: `main`, `release/MAJOR.x`.
Without an explicit selection, versions with a non-zero patch number select the matching release baseline;
zero-patch versions such as `3.6.0` require an explicit selection.

Release tags such as `v3.5.2` identify committed allocation baselines for version comparisons.

To select the baseline explicitly:

```bash
./gradlew allocationTests -PallocationBaseline=release/3.x

# Run one suite
./gradlew clientTests --tests benchmarks.client.ClientPluginAllocationTest -PallocationBaseline=release/3.x
```

## Test coverage

| Suite | Scenarios | Engines |
|---|---|---|
| [Server calls](src/test/kotlin/server/) | Hello world, file response, typed JSON round-trip | CIO, Jetty, Netty, Tomcat |
| [Client calls](src/test/kotlin/client/) | Small text, file response, 512 KiB streaming upload/download, 2 MiB gzip decoding | CIO, Apache 5, OkHttp, Java |
| [Client plugins](src/test/kotlin/client/ClientPluginAllocationTest.kt) | ContentNegotiation + kotlinx.serialization JSON round-trip | n/a |

Engine suites cover HTTP/1.1 and HTTP/2 over TLS. CIO supports HTTP/1.1 only.
Plugin benchmarks measure the complete request/response cycle, not isolated plugin overhead.

## View results

```bash
# Start web server to view reports
./gradlew reportServer
```

Open the printed URLs to inspect allocations by type or call stack.

| Location | Contents |
|---|---|
| `build/allocations/` | Results from ordinary allocation test runs |
| `allocations/main/`, `allocations/release-MAJOR.x/` | Saved baselines, tracked with Git LFS |
| `allocations/tolerances.json` | Shared default limits and documented per-location variance |

Reports show measured allocations, including increases that are within the allowed tolerance.

Scenarios are grouped within each location.
Each scenario has a `.json` summary and a `_sites.json` call-stack report.
Engine reports use `server/SCENARIO[ENGINE].json` or `client/SCENARIO[ENGINE].json`,
with HTTP/2 reports under the group's `http2/` subdirectory.

## How measurement works

- Warm up the JIT and allocation sampler, then measure 300 requests per attempt.
- Retry up to twice if the default increase allowance is exceeded, keeping the lowest complete snapshot.
- Evaluate that snapshot against the default allowance and any applicable documented variance.

See [BaseAllocationTest.kt](src/test/kotlin/BaseAllocationTest.kt) and
[JitWarmup.kt](src/test/kotlin/utils/JitWarmup.kt) for measurement and warmup settings.

Allocation suites live in packages `benchmarks.client` and `benchmarks.server`.
Keep measured payload types outside `benchmarks.*`: the tracker ignores allocations of types in that namespace.

## Investigate or update a baseline

Use the [`allocations` skill](../.agents/skills/allocations/SKILL.md) for investigating diffs,
updating baselines, and preparing release reports.

For a failure, inspect the raw location deltas and call stacks before changing the baseline.
[Known variations](known-variations.md) lists recognized measurement artifacts.

### Record baselines on CI

Commit baselines only from TeamCity builds. CI runs on Linux/x86_64, and some scenarios allocate differently on macOS/aarch64:

| Report | Linux/x86_64 compared to macOS/aarch64 |
|---|---|
| `client/streamingRoundTrip[CIO]` | +5.6 to +6.8 KB, mostly `ByteChannel` suspensions |
| `client/http2/streamingRoundTrip[Java]` | +10 to +23 KB |
| `server/http2/fileResponse[Jetty]`, `server/http2/fileResponse[Tomcat]` | +1.4 to +1.9 KB, mostly `HeapByteBuffer` |

These reports can therefore differ from the committed baseline in local runs without any code change.
To evaluate a change locally, measure both Ktor versions on the same machine and compare the results with each other.

### Record a local baseline

For local comparisons only, don't commit the result:

```bash
./gradlew allocationTests -PallocationBaseline=release/3.x -PsaveReports=true
```

**This replaces the selected baseline and skips allocation assertions. It is not a validation run.**
Every scenario is measured three times, and the lowest complete snapshot is saved.

Review the changed snapshots, call-site evidence, and attempt spreads before accepting an update.
