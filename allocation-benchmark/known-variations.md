# Known allocation measurement artifacts

Allocation totals are sensitive to scheduler timing, pool state, and the shared benchmark runtime. This file documents recurring patterns that can be classified as measurement artifacts **only after their allocation call sites match the pattern below**.

A matching total or source-file name is not sufficient. Always inspect the sites:

```bash
# New snapshots are in build/allocations/
python3 .agents/skills/allocations/scripts/check_sites.py --local \
  "client/SCENARIO[ENGINE]" FileName.kt

# Compare committed revisions
python3 .agents/skills/allocations/scripts/check_sites.py vOLD..vNEW \
  "client/SCENARIO[ENGINE]" FileName.kt
```

Keep the raw delta in reports even when it matches a known artifact. Investigate normally if the relevant production source changed, a new stack trace appeared, or the pattern does not satisfy the checks below.

## OkHttp segment-pool hit rate

**Usually visible in:** `client/helloWorld[OkHttp]` and the OkHttp `streamingRoundTrip` reports, occasionally other OkHttp scenarios.

**Cause:** scheduler timing changes whether Okio segments and their backing arrays are reused or newly allocated. This appears in both response-body copying and request URL parsing.

### Response-body copying

**Observable call-site pattern:**

- `OkHttpEngine.kt` gains or loses `[B` allocations under the `toChannel` response-body copy path.
- The delta is dominated by approximately 8 KiB arrays and is close to a whole-number multiple of that size.
- The same body-copy stack exists on both sides; only its count changes.
- Smaller `ByteChannel.kt` suspension-count movements may offset part of the array delta.

**Classify response-body changes as this artifact only when:**

1. `check_sites.py` points to the existing `OkHttpEngine.toChannel` body-copy stack.
2. Raw `_sites.json` confirms that the dominant type is `[B` and that the count changed.
3. No new buffer-allocation stack was introduced by the compared source range.
4. Any deterministic OkHttp changes at other sites are accounted for separately.

### Request URL parsing

**Observable call-site pattern:**

- `OkHttpEngine.kt` gains or loses `[B` allocations under `convertToOkHttpRequest`, at the `url(url.toString())` call.
- `okio.Segment` allocations at the same stack move in the same direction. The entry may appear or disappear when a small movement rounds to or from zero after per-request normalization.
- The same URL-conversion stack exists on both sides, and the `[B` allocated size changes without a production-source change on this path.
- The normalized per-request delta need not be a whole 8 KiB multiple because occasional pool misses across the full measurement are divided by the request count.
- Movements in other OkHttp scenarios at the same stack may offset part of the delta.

**Classify request URL changes as this artifact only when:**

1. `check_sites.py` points to the existing `OkHttpEngine.convertToOkHttpRequest` URL-conversion stack.
2. Raw `_sites.json` confirms that `[B` dominates the delta and `okio.Segment` is present at the same stack.
3. No new allocation stack or type other than the paired `okio.Segment` movement was introduced by the compared source range.
4. The compared production source did not change the URL-conversion path.
5. Any deterministic OkHttp changes at other sites are accounted for separately.

### Response-copy lock contention

`java.util.concurrent.locks.AbstractQueuedSynchronizer$ExclusiveNode` allocations under the existing `OkHttpEngine.kt` response-copy lambda (`writeAvailable`) vary with contention on OkHttp's internal locks. Treat them as part of this artifact only when no other type changes at that stack.

Investigate as a regression when the increase comes from another stack, includes new allocation types, or does not satisfy the applicable pattern above.

The configured `OkHttpEngine.kt` bounds for `client/helloWorld[OkHttp]` and both OkHttp `streamingRoundTrip` reports are stored in `allocations/tolerances.json`. Bounds are assertion policy, not permission to skip the call-site checks.

## `ByteChannel` suspension-path redistribution

**Usually visible in:** compressed and streaming client responses across CIO, Java, Apache, and OkHttp.

**Cause:** producer/consumer timing changes whether a channel read completes directly or suspends and resumes later.

**Observable call-site pattern:**

- `ByteChannel.kt` changes are concentrated under `awaitContent`, `readBuffer`, `readRemaining`, `toByteArray`, or `sleepWhile` paths.
- Existing continuation/state-machine allocations move between direct stacks and stacks containing `invokeSuspend`, `resumeWith`, or `SavedCall`.
- Common types include `CancellableContinuationImpl`, `DispatchedContinuation`, and generated coroutine state-machine objects.
- Paired increases and decreases often appear in `ByteReadChannelOperations.kt` or `ByteWriteChannelOperations.kt` while the response payload and request count remain unchanged.

**Classify as this artifact only when:**

1. The compared Ktor range does not change the relevant channel implementation.
2. Sites are existing suspension/resumption paths rather than a new caller.
3. The movement is primarily a count redistribution between those paths.
4. Large pooled byte-array changes are analyzed separately as pool-hit-rate variation.

A net `ByteChannel.kt` delta by itself is not enough. A new caller, a new continuation type, or changed channel source requires normal investigation.

`client/streamingRoundTrip[OkHttp]` is small enough (about 35 KB) that this redistribution alone reaches the default tolerance, so its `ByteChannel.kt` bound is configured in `allocations/tolerances.json`.

## CIO socket-read and selector cadence

**Usually visible in:** `client/fileResponse[CIO]`, `client/gzipDecodedResponse[CIO]`, and `client/streamingRoundTrip[CIO]`.

**Cause:** socket readiness and coroutine scheduling change the number of read, flush, and selector resumptions needed to consume the same response.

**Observable call-site pattern:**

- Correlated movements appear across several of:
  - `CIOReader.kt`
  - `ByteWriteChannelOperations.jvm.kt`
  - `ActorSelectorManager.kt`
  - `SelectorManagerSupport.kt`
  - `ByteChannel.kt`
- The stacks remain in the existing socket-read, channel-flush, and selector-resume loops.
- Increases in reader/selector files are commonly offset by decreases in `ByteChannel.kt`, or vice versa.
- No single new allocation site explains the total.

**Classify as this artifact only when:**

1. The correlated network/channel files are unchanged in the compared source range.
2. Call-site counts move on existing read/select loops.
3. Request routing and connection mode are unchanged.
4. Any change in request-body or connection-close logic is checked independently.

Do not attribute a CIO delta to this artifact merely because several CIO files changed; the correlation and existing call paths must both be present.

## Apache response-queue segment boundaries

**Usually visible in:** `client/gzipDecodedResponse[Apache]` and `client/streamingRoundTrip[Apache]`.

**Cause:** producer/consumer timing changes whether `ApacheResponseConsumer`'s coroutine channel crosses an internal queue-segment boundary.

**Observable call-site pattern:**

- Allocations appear or disappear at the existing `messagesQueue.trySend(src.copy())` site in `ApacheResponseConsumer.kt`.
- `Object[]`, `ChannelSegment`, and `AtomicReferenceArray` allocations move together in whole segment groups.
- The response-consumer source is unchanged and the underlying callback/task count remains otherwise stable.
- `ByteChannel.kt` suspension changes may partially offset the queue-segment delta.

**Classify as this artifact only when:**

1. Raw `_sites.json` shows the segment backing structures at the same `trySend` stack.
2. Their counts move together as a queue-segment group.
3. No new Apache response-consumer call path was introduced.

`check_sites.py` groups normalized stack traces, so different allocated types at the same source line can be displayed under one type. Inspect the raw `_sites.json` entries before concluding that a single type caused the complete delta.

## Shared server test classpath scanning

**Usually visible in:** `server/fileResponse` across several or all server engines.

**Cause:** every server engine benchmark runs on the same test runtime classpath. Adding a dependency for one engine can make static-content resource discovery scan additional classpath entries for every engine.

**Observable call-site pattern:**

- A similar delta appears across multiple server engines.
- The common location is `StaticContentResolution.kt` under `ClassLoader.getResources` or equivalent resource enumeration.
- The engine-specific static-content implementation is unchanged, while the benchmark runtime classpath changed.

**Classify as this artifact only when:**

1. Call sites point to classpath resource enumeration.
2. The cross-engine deltas are consistent with the same added or removed classpath entries.
3. Static-content source changes do not independently explain the movement.

This artifact is deterministic for a given classpath rather than scheduler volatility, but it describes benchmark-runtime growth rather than per-engine request processing.

## Tomcat HTTP/2 stream input buffer

**Usually visible in:** `server/http2/jsonRoundTrip[Tomcat]`, the only Tomcat HTTP/2 scenario that reads a request body.

**Cause:** Tomcat creates a stream's input buffers lazily in `Stream.StreamInputBuffer.ensureBuffersExist()`: a `ByteBuffer.allocate(initialWindowSize)` and a `byte[initialWindowSize]`, about 64 KiB each. Ktor's `ServletReader.run` calls `input.setReadListener(this)`, which reaches `isReadyForRead()` and creates the buffers on the measured thread unless Tomcat's own thread has already created them while receiving the request body. Which thread wins depends on timing; the Ktor code on the path is unchanged.

**Observable call-site pattern:**

- `[B` allocations under `ServletReader.kt` `run` at the `setReadListener` line, with a per-request count that rounds to 0 because each occurrence is two large arrays spread over the whole measurement.
- A matching small `java.nio.HeapByteBuffer` movement at the same stack.
- Large spread between attempts. Observed: one occurrence in 300 requests locally (+437 bytes), and attempts of 34.84, 53.53 and 54.68 KB against a 30.93 KB baseline on CI build 472387.

**Classify as this artifact only when:**

1. Raw `_sites.json` shows the increase in `[B` at the `ServletReader.kt` `setReadListener` stack, with no other changed types beyond the paired `HeapByteBuffer`.
2. The servlet reader and Tomcat versions did not change the read-listener path in the compared range.
3. Other files in the report are checked against the default tolerance.

The configured bound is in `allocations/tolerances.json`.

## Adding a known artifact

Add an entry only after the pattern has recurred or a same-revision rerun has reversed/reproduced it. Document:

1. affected scenarios and engines;
2. the runtime mechanism;
3. exact source files, functions, allocation types, and stack pattern;
4. checks that distinguish it from a real regression; and
5. any bounded tolerance configured in `allocations/tolerances.json`.

A tolerance should be report- and location-specific, bounded from observed evidence, and reference the corresponding section in this file.
