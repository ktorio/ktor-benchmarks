## Allocation Benchmark Results: 3.6.3 → (pending)

> ⚠️ This report was generated with AI assistance and may contain incorrect attributions or false claims. Please verify before publishing.

### Key Takeaways

**Improvements**

- **Server calls create per-call state only when it is used, saving 1.0–2.7 KB per request on every engine and protocol.**
  [KTOR-10131 / #5983](https://github.com/ktorio/ktor/pull/5983) makes the per-call receive/send pipelines, their attribute maps, `DelegateHeaders`, routing parameters and cookies lazy. It also creates `RoutingCall` once per call and skips `discard()` when the request body is already closed. `DelegateHeaders.get()` now delegates to the engine headers' `get()`, so the engines' `getAll` sequences disappear; this is the biggest single saving on CIO `jsonRoundTrip`. `AttributeKey` caches its hash, saving 24–96 bytes per client request.

- **Netty HTTP/2 file responses allocate 61% less (−166.7 KB), and HTTP/1 file responses 20% less (−7.2 KB).**
  [KTOR-10159 / #5999](https://github.com/ktorio/ktor/pull/5999) writes contiguous 16 KiB buffers and coalesces HTTP/2 flushes. That removes 182 KB of heap copies of composite buffers per request and halves the data frames. TLS encryption is now measured under `Http2WriteCoalescingHandler` rather than the response pipeline. That handler also brings Netty's own flushes into the measured stacks (about 0.3–0.6 KB per request), so part of the remaining TLS allocations is newly visible rather than new. The same PR parses `HTTP/2` on the fast path and creates the HTTP/2 body actor lazily (−1.7 KB on `http2/helloWorld[Netty]`).

- **Netty merges each request's job and pipeline coroutine and parses query parameters lazily, saving about 240–280 bytes per HTTP/1 request.**
  [KTOR-10159 / #6018](https://github.com/ktorio/ktor/pull/6018) replaces the call job, the launched coroutine and the active-calls queue with one `NettyRequestCoroutine`. [KTOR-461 / #6064](https://github.com/ktorio/ktor/pull/6064) drops the eager `QueryStringDecoder` (−56 bytes on every Netty report).

- **Netty no longer schedules a write-timeout task per write by default (−3 KB on `fileResponse[Netty]`, −104 bytes on `helloWorld`/`jsonRoundTrip`).**
  [KTOR-814 / #5926](https://github.com/ktorio/ktor/pull/5926) changes the `responseWriteTimeoutSeconds` default from 10 to 0 and relies on per-channel idle timeouts. This is a change of default rather than an optimisation of the same work.

**Regressions and trade-offs**

- **HTTP/1 servers validate the `Host` header on every request, adding 120 bytes per request on every engine.**
  [KTOR-10190 / #6068](https://github.com/ktorio/ktor/pull/6068) rejects invalid `Host` values (RFC 9112). Validation takes substrings of the host and port and boxes the port.

  **Avoidable:** `isValidHostHeader` could check the host and port by index range and parse the port without boxing (estimated −120 bytes per request).

- **`ByteChannel.readBuffer` no longer moves flushed data, so readers make extra `awaitContent()` calls: +56 bytes on simple calls and +0.3–1.6 KB per 512 KiB client streaming round trip (likely).**
  [KTOR-7729 / #5979](https://github.com/ktorio/ktor/pull/5979) stops flushing inside a property getter, which corrupted the kotlinx-io buffer pool when called from unexpected threads. The Apache request producer also runs extra produce rounds (+0.5 KB on HTTP/1, +1.8 KB on HTTP/2 streaming). `http2/streamingRoundTrip[Java]` gains a stable +4.8 KB, mostly extra suspensions in the response `discard()`. Two reruns reproduce it, but this PR explains only part of it (cause under investigation).

- **Jetty cancels calls on client disconnect, adding 64 bytes to `helloWorld` and `jsonRoundTrip`.**
  [KTOR-10229 / #6055](https://github.com/ktorio/ktor/pull/6055) keeps a lazy failure-aware response and passes a failure callback to the request body reader.

**Measurement notes**

- The tables and attributions compare local measurements (macOS arm64) of Ktor `main` revision [`fbe0e560cc`](https://github.com/ktorio/ktor/commit/fbe0e560cc) and 3.6.3 with the same benchmark revision: lowest of three attempts.
- The committed `main` baseline uses Linux values from [TeamCity build 472387](https://ktor.teamcity.com/buildConfiguration/Ktor_AllocationTests/472387) for 48 reports, because some scenarios allocate differently on Linux: `client/streamingRoundTrip[CIO]` has about 20% more `ByteChannel` suspensions (+5.6 KB), and `server/http2/fileResponse[Jetty]` and `[Tomcat]` allocate +1,456 bytes of `HeapByteBuffer` on the TLS write path. Two reports keep local values: `client/http2/streamingRoundTrip[OkHttp]` (JIT warmup timed out on CI, so there is no dump) and `server/http2/jsonRoundTrip[Tomcat]` (all CI attempts include the [Tomcat HTTP/2 stream input buffer](known-variations.md#tomcat-http2-stream-input-buffer) variance, now covered by a tolerance).
- `http2/helloWorld[OkHttp]` (−2.2 KB) and `http2/fileResponse[OkHttp]` (−3.7 KB) reverse Okio segment-pool misses recorded in the 3.6.3 baseline. The URL conversion code is unchanged.
- Small additional savings: CIO sockets no longer allocate an `AtomicBoolean` (−16 bytes, [KTOR-10221 / #6061](https://github.com/ktorio/ktor/pull/6061)), and `SavedHttpCall` lost a field (−16 bytes, [KTOR-9729 / #5774](https://github.com/ktorio/ktor/pull/5774)).

---

### Client

<details>
<summary><code>helloWorld</code> · <code>fileResponse</code> · <code>gzipDecodedResponse</code> · <code>streamingRoundTrip</code> · <code>http2/helloWorld</code> · <code>http2/fileResponse</code> · <code>http2/gzipDecodedResponse</code> · <code>http2/streamingRoundTrip</code></summary>

#### `helloWorld` — small text response

| Engine | Consumed (pending) | Baseline (3.6.3) | Δ |
|--------|---------------:|---------------:|--:|
| CIO | 39.71 KB | 39.77 KB | **−64 bytes** |
| Apache | 26.33 KB | 26.34 KB | **−8 bytes** |
| OkHttp | 21.70 KB | 21.70 KB | **−8 bytes** |
| Java | 23.72 KB | 23.75 KB | **−31 bytes** |

#### `fileResponse` — static file download

| Engine | Consumed (pending) | Baseline (3.6.3) | Δ |
|--------|---------------:|---------------:|--:|
| CIO | 2358.38 KB | 2358.41 KB | **−26 bytes** |
| Apache | 2552.69 KB | 2552.76 KB | **−68 bytes** |
| OkHttp | 2338.43 KB | 2338.47 KB | **−36 bytes** |
| Java | 2343.67 KB | 2343.70 KB | **−29 bytes** |

#### `gzipDecodedResponse` — gzip-compressed response decoded by the client

| Engine | Consumed (pending) | Baseline (3.6.3) | Δ |
|--------|---------------:|---------------:|--:|
| CIO | 4270.53 KB | 4270.70 KB | **−175 bytes** |
| Apache | 4259.73 KB | 4260.25 KB | **−524 bytes** |
| OkHttp | 4255.02 KB | 4256.59 KB | **−1,608 bytes** |
| Java | 4249.74 KB | 4249.70 KB | **+39 bytes** |

#### `streamingRoundTrip` — 512 KiB streamed upload echoed back

| Engine | Consumed (pending) | Baseline (3.6.3) | Δ |
|--------|---------------:|---------------:|--:|
| CIO | 110.78 KB | 110.37 KB | **+414 bytes** |
| Apache | 551.74 KB | 551.20 KB | **+552 bytes** |
| OkHttp | 36.16 KB | 35.52 KB | **+655 bytes** |
| Java | 599.24 KB | 596.91 KB | **+2,382 bytes** |

#### `http2/helloWorld` — small text response

| Engine | Consumed (pending) | Baseline (3.6.3) | Δ |
|--------|---------------:|---------------:|--:|
| Apache | 25.87 KB | 25.88 KB | **−8 bytes** |
| OkHttp | 21.71 KB | 23.84 KB | **−2,182 bytes (−8.94%)** |
| Java | 24.21 KB | 24.27 KB | **−64 bytes** |

#### `http2/fileResponse` — static file download

| Engine | Consumed (pending) | Baseline (3.6.3) | Δ |
|--------|---------------:|---------------:|--:|
| Apache | 2566.81 KB | 2566.78 KB | **+30 bytes** |
| OkHttp | 2340.86 KB | 2344.60 KB | **−3,829 bytes** |
| Java | 2346.31 KB | 2346.36 KB | **−59 bytes** |

#### `http2/gzipDecodedResponse` — gzip-compressed response decoded by the client

| Engine | Consumed (pending) | Baseline (3.6.3) | Δ |
|--------|---------------:|---------------:|--:|
| Apache | 4260.04 KB | 4261.62 KB | **−1,617 bytes** |
| OkHttp | 4245.37 KB | 4248.16 KB | **−2,858 bytes** |
| Java | 4249.15 KB | 4250.41 KB | **−1,282 bytes** |

#### `http2/streamingRoundTrip` — 512 KiB streamed upload echoed back

| Engine | Consumed (pending) | Baseline (3.6.3) | Δ |
|--------|---------------:|---------------:|--:|
| Apache | 628.18 KB | 626.30 KB | **+1,924 bytes** |
| OkHttp | 152.96 KB | 153.11 KB | **−150 bytes** |
| Java | 1248.00 KB | 1243.33 KB | **+4,786 bytes** |

</details>

### Client plugins

| Scenario | Consumed (pending) | Baseline (3.6.3) | Δ |
|----------|---------------:|---------------:|--:|
| `jsonRoundTrip` (CIO, ContentNegotiation) | 47.92 KB | 47.95 KB | **−36 bytes** |

### Server

<details>
<summary><code>helloWorld</code> · <code>fileResponse</code> · <code>jsonRoundTrip</code> · <code>http2/helloWorld</code> · <code>http2/fileResponse</code> · <code>http2/jsonRoundTrip</code></summary>

#### `helloWorld` — small text response

| Engine | Consumed (pending) | Baseline (3.6.3) | Δ |
|--------|---------------:|---------------:|--:|
| Jetty | 5.88 KB | 6.71 KB | **−848 bytes (−12.34%)** |
| Tomcat | 11.99 KB | 12.71 KB | **−739 bytes (−5.68%)** |
| Netty | 4.67 KB | 6.17 KB | **−1,536 bytes (−24.30%)** |
| CIO | 10.86 KB | 12.03 KB | **−1,199 bytes (−9.73%)** |

#### `fileResponse` — static file download

| Engine | Consumed (pending) | Baseline (3.6.3) | Δ |
|--------|---------------:|---------------:|--:|
| Jetty | 33.75 KB | 35.13 KB | **−1,422 bytes** |
| Tomcat | 41.08 KB | 42.44 KB | **−1,390 bytes** |
| Netty | 27.19 KB | 34.18 KB | **−7,157 bytes (−20.45%)** |
| CIO | 34.07 KB | 35.86 KB | **−1,838 bytes (−5.01%)** |

#### `jsonRoundTrip` — JSON request and response through ContentNegotiation

| Engine | Consumed (pending) | Baseline (3.6.3) | Δ |
|--------|---------------:|---------------:|--:|
| Jetty | 11.52 KB | 12.70 KB | **−1,216 bytes (−9.35%)** |
| Tomcat | 17.96 KB | 18.91 KB | **−965 bytes** |
| Netty | 12.01 KB | 13.59 KB | **−1,612 bytes (−11.59%)** |
| CIO | 19.73 KB | 22.22 KB | **−2,545 bytes (−11.19%)** |

#### `http2/helloWorld` — small text response

| Engine | Consumed (pending) | Baseline (3.6.3) | Δ |
|--------|---------------:|---------------:|--:|
| Jetty | 6.51 KB | 7.50 KB | **−1,016 bytes (−13.23%)** |
| Tomcat | 21.59 KB | 22.43 KB | **−859 bytes** |
| Netty | 9.12 KB | 12.05 KB | **−2,995 bytes (−24.28%)** |

#### `http2/fileResponse` — static file download

| Engine | Consumed (pending) | Baseline (3.6.3) | Δ |
|--------|---------------:|---------------:|--:|
| Jetty | 82.23 KB | 83.80 KB | **−1,608 bytes** |
| Tomcat | 86.73 KB | 88.41 KB | **−1,719 bytes** |
| Netty | 102.56 KB | 265.39 KB | **−166,733 bytes (−61.35%)** |

#### `http2/jsonRoundTrip` — JSON request and response through ContentNegotiation

| Engine | Consumed (pending) | Baseline (3.6.3) | Δ |
|--------|---------------:|---------------:|--:|
| Jetty | 14.32 KB | 15.22 KB | **−924 bytes (−5.93%)** |
| Tomcat | 30.93 KB | 32.09 KB | **−1,186 bytes** |
| Netty | 16.63 KB | 18.36 KB | **−1,771 bytes (−9.42%)** |

</details>

> [!TIP]
> To see full per-file allocation diffs, ask your coding agent: *"show allocation diffs for 3.6.3..main"*,
> or run the script manually:
> ```
> python3 .agents/skills/allocations/scripts/compute_diff.py --old-baseline release/3.x --new-baseline main v3.6.3..main
> ```
