# Investigating allocation diffs

Before classifying any movement as measurement noise, read `allocation-benchmark/known-variations.md`. Its call-site patterns are required identification criteria, not a whitelist based on scenario totals or source-file names. If a pattern does not match completely, investigate the change normally.

## Reading the diff output

From `compute_diff.py` output, identify:

**Known variances** — `allocation-benchmark/allocations/tolerances.json` documents bounded measurement artifacts. When a known variance is relevant to a comparison, the scripts report its configured bound, reason, and reference for the matching location. Never hide the raw delta. Treat a change as known variance only when it remains within the bound and `check_sites.py` confirms the call sites match the corresponding pattern in `allocation-benchmark/known-variations.md`. Investigate excess, new call sites or allocation types, and incomplete pattern matches normally.

**Consistent changes** — files that moved by a similar amount across *multiple* engines/scenarios point to a shared cause.

**Large outliers** — a single-file change that is 10× larger than the rest deserves individual explanation.

**Correlated files** — files that always move together probably share a root cause; group them. Inspect repeated or offsetting location changes even when their report total remains within tolerance. A tolerance pass does not establish that the underlying changes are measurement noise.

## Quick investigation — inspecting call sites

Use `check_sites.py` to see added/removed/changed stack traces for a specific source file. Run from the ktor-benchmarks root.

Run it for **every significant change** — including ones already explained by a hint and correlated location movements hidden by a small net report delta. Matching file names between a PR and the diff is not sufficient verification; the call site data is the authoritative confirmation. Treat a repeated pattern across scenarios or runs as significant even if each report remains within the default tolerance.

**Mode selection:** Use `--local` only when the new dumps are in `build/allocations/` and have not yet been committed as the baseline. Once the baseline is committed, use git mode instead — `--local` will produce a zero diff.

The `SCENARIO` argument is the report path relative to the selected baseline root without the `_sites.json` suffix — e.g. `server/helloWorld[CIO]`, `client/streamingRoundTrip[CIO]`, `client/http2/helloWorld[Java]`, `server/http2/helloWorld[Netty]`, or `client-plugins/jsonRoundTrip`. Call reports include a literal `[ENGINE]` suffix; client-plugin reports have no engine suffix. Historical baselines may use unprefixed server paths such as `helloWorld[CIO]`. Use the report path as stored in the baseline being investigated.

Set `BASELINE` to `main` or the applicable `release/MAJOR.x` for the Ktor branch being investigated.

**Local mode** (new dumps in `build/allocations/`):
```bash
python3 .agents/skills/allocations/scripts/check_sites.py --baseline BASELINE --local \
  "SCENARIO" \
  FileName.kt \
  --json
```

**Git mode** (comparing two commits). For a release use `vOLD..vNEW`; for an in-progress update where the new tag doesn't exist yet, omit `..vNEW` — it defaults to `HEAD`:
```bash
python3 .agents/skills/allocations/scripts/check_sites.py --baseline BASELINE \
  vOLD_VERSION[..vNEW_VERSION] \
  "SCENARIO" \
  FileName.kt \
  --json
```

The allocation types and stack frames in the structured output are authoritative: they confirm exactly what is being allocated and from which call path. When the script reports known-variance metadata, verify these frames against its reason before accepting the exclusion.

## Deep investigation — attributing changes to PRs

Use this when no PR hints were provided, or to confirm an attribution that is still unclear after inspecting call sites.

Resolve **Ktor repo path** — see Prerequisites in SKILL.md.

The caller must supply the git commit range (e.g. `vOLD..vNEW` for a release, `v{PREV_VERSION}..HEAD` for an in-progress update).

**a) For each file showing a significant change, find which commit in the range touched it:**
```bash
git log --oneline RANGE -- "**/TheFile.kt"
```

**b) Get PR details for relevant commits** — resolve **gh CLI** (see Prerequisites in SKILL.md):
```bash
gh pr view PR_NUMBER --repo ktorio/ktor --json title,body
```

**c) Extract YouTrack issue ID** — check the PR title and body (from step b) for a `KTOR-XXXX` reference. This is the fastest path and usually sufficient.

If no issue ID is found in the PR, fall back to **YouTrack MCP** — resolve **YouTrack MCP** (see Prerequisites in SKILL.md); skip if unavailable. Search for issues resolved in the relevant release:
```text
project: KTOR {Target release}: VERSION #Resolved
```
Cross-reference the YouTrack issues with the commits and PRs to confirm attribution.

Attribution format in reports: `[KTOR-XXXX / #YYYY](PR_URL)` — both the YouTrack issue ID and the PR number in the link text, linking to the PR URL. Omit the YouTrack part if no issue is associated.

If no commit or PR can be found for a significant change, write "cause under investigation" — don't omit the change.

## Check whether regressions are avoidable

For each regression with a confirmed cause, read the code at the allocating call sites in the Ktor version being measured. Record the regression as avoidable only when you can name a specific change that removes the allocation and keeps the behavior, including the correctness fix that introduced it.

- Estimate the saving from the call sites that the change would remove, not from the total regression.
- Cover only allocations introduced in the investigated range. Mention older ones to the user separately, not in the report.
- Look for an existing YouTrack issue to link. Never invent an issue ID.

Include the avoidable regressions in the findings presented to the user. The report format is in the [report template](report-template.md).
