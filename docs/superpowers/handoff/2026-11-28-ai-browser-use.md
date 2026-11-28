# Handoff: AI browser use (plan in progress)

Branch `ccr-30297095-de9p3e`. Spec: `docs/superpowers/specs/2026-11-28-ai-browser-use-design.md`. Plan: `docs/superpowers/plans/2026-11-28-ai-browser-use.md` (5 tasks). GitHub: #15 (browser use), #16 (SearXNG, next), #6 (AI epic).

The branch also carries, ahead of this plan: the folders-sidebar toggle/panel-corner fix (256e9f3) and the assistant's `queue_download` action (b16ecfe).

## Status

- Task 1 (site rules, capability tiers, DuckDuckGo removed): done, reviewed after 3 fix rounds.
- Task 2 (clean-session browser, page port): implemented through fix round 3 (5cbff30, ce9ceae).
  Round-3 re-review: host tracking fixed; **still open (fix before Task 3):**
  1. `onPageFinished` runs `snapshot()` in the background and `PageTracker.accept` publishes it as
     `ready=true`, so after the owner navigates and hands back, an old element number (ids restart
     at 1 on a new document) passes `actionTarget` on a page the assistant never read. Fix: the
     background read must keep `ready=false` (or not publish elements); only `elements()` or the
     read returned by `act`/`open`/`navigate` marks the page seen. Add a PageTracker test for a
     read after `onPageFinished`.
  2. `ownerNavigation` can stick at true (set in `ownerDriving(true)` before the gate decision;
     blocked schemes, downloads, 204/aborted loads never reach `onPageFinished`), letting later
     page-initiated redirects through ungated. Fix: set it only when the decision is Allow and a
     load actually starts, or clear it at hand-back unless a load is in flight.
  3. `elements()` should call `assistantActing()` like the other assistant calls.
  Follow-up (non-blocking): a per-document random token stored by page.js during snapshot and
  checked by the act script, so a new document can't be clicked with old ids.
- Tasks 3–5: not started.

## Owner decisions

- A Never rule on a parent domain overrides allowances on its subdomains (implemented in Task 1).
- Browser sessions start clean every time; the browser renders over the centre area with Files | Browser tabs.
- **When the whole plan is done and reviewed, merge the branch onto `main`** (the owner wants to update the app; pushing to main starts the release workflow).

## Notes the next tasks must apply

### Task 3

1. Every `hostFor` must return a host via `SiteRules.normalizeHost` (or null), never throw (return null on malformed args): `browser_open` → destination host; others → current page host.
2. Make the built-in "For anything on the web, use the browser_* tools…" note (added to AiContext in Task 1) conditional: only when at least one browser_* tool is offered this request (tools on, Browse not NEVER, browser supported).
3. Time-of-check: the current host is read before an ASK prompt; re-check it just before running the action, and if it changed, re-resolve the tier (ask again or deny per the new host's rules).
4. (from Task 2) `BrowserPage.navigationGate` blocks every cross-host navigation until you set it. Your gate must block hosts whose resolved Browse tier is NEVER and must NOT special-case `ownerInControl` (Task 2 no longer calls the gate while the owner drives; a gate call that sees ownerInControl=true is a page-initiated hop queued while the assistant drove).
5. (from Task 2) Cross-host form POSTs are being blocked in Task 2's fix round (shouldInterceptRequest); no extra form-action check needed in Task 3 unless Task 2's report says otherwise.
6. (from Task 2) `PageState.download` carries the URL of a download the browser refused; return the "use queue_download" hint from it.
7. (from Task 2 review) After a click/submit that triggered a gated cross-host navigation, report "The page wants to go to <host> — waiting for approval" (or "Not allowed on <host>"), not "nothing happened".
8. needsOwner is defence for benign pages only (a hostile page can patch the DOM). Never treat it as a security boundary; the approval card for browser_type must show the exact text and the host.

### Task 4


1. (from Task 2) `WebViewBrowserPage.view` must be shown with the Activity as its context (wrap/attach so `<select>` popups and JS dialogs work).
2. (from Task 1 review) In Settings → site exceptions, a parent-domain Never overrides subdomain rules (owner decision); show subdomain rules that are overridden this way as "overridden by <parent> Never".

## Full progress log (rulings, deferred minor findings)

    # SDD ledger — plan: docs/superpowers/plans/2026-11-28-ai-browser-use.md
    
    Spec: docs/superpowers/specs/2026-11-28-ai-browser-use-design.md
    Branch: ccr-30297095-de9p3e (session branch, restarted from main f32fad4; holds the sidebar/corner fix 256e9f3 and queue_download b16ecfe ahead of this plan). Plan commit: 72aa743.
    Ruling: execute on the session branch (owner said "Implement"; session git rules restrict pushes to this branch) — cost if wrong: none.
    Ruling: execution method = subagent-driven (owner's standing "step by step" preference; "Implement" = plan approval) — cost if wrong: owner redirects.
    Baseline: 337 tests / 0 failures / 0 lint errors at b16ecfe (my own full check).
    
    ## Pre-flight scan
    
    | Tasks | Shared file/interface | Produced vs consumed | Finding |
    |---|---|---|---|
    | 1→3 | BrowserAction, BrowserCapability, AiApprovals.tierFor(action,args,host), allowOnSite | 3 implements BrowserAction | consistent |
    | 1→4 | AiDao site rules, capability tiers | 4 settings UI | consistent |
    | 1 webkit dep → 2 | androidx.webkit added in 1, used in 2 | consistent |
    | 2→3 | BrowserPage, BrowserSession, PageModel, StaleElementException, navigationGate | 3 sets gate | consistent |
    | 3→4 | onBrowserUsed(), ownerInControl | 4 UI | consistent |
    | 1 AiAgent host supplier vs 3 ChatSession | 1 adds `() -> String?` param; 3 wires it from BrowserSession | R1 |
    | 3 screenshot registration vs canSeeImages | per-connection flag known at request time | R2 |
    | each task self | tests vs code | agree | ok |
    
    - R1: Task 1 adds the host-supplier parameter with default `{ null }`; Task 3 wires it to `BrowserSession.active?.state?.value?.url` host — cost: none.
    - R2: `browser_screenshot` is always registered but hidden from the tool list (and refused) when the active connection's `canSeeImages` is false — simpler than per-connection registration — cost: none.
    
    ## Progress
    Task 1: dispatched (base 72aa743)
    Task 1: implementer DONE 43f6d4a (348 tests, 0 lint; no separate RED run; jsoup removed); review dispatched
    Task 1 review (opus): Needs fixes — I1 trailing-dot host escapes NEVER; I2 hosts not normalized at the policy boundary (tierFor/resolve/allowOnSite); I3 per-site NEVER should say "Not allowed on <host>".
    Task 1: minor (→ owner + Task 4): an older subdomain ALLOW still wins after the owner sets the parent to NEVER (most-specific rule) — Settings should show/offer to remove overriding sub-rules; ask owner whether parent NEVER should win.
    Task 1: minor (deferred): tool-list filter calls tierFor(it) with "{}"/null host instead of capabilityTier; hostFor runs outside try; no test for always-allow with unknown host; no observed RED run.
    Owner decision: a NEVER on a parent domain overrides sub-domain ALLOW/ASK (sent to Task 1 fix round; spec updated).
    Task 1: fix round 1/5 (3 addressed + owner decision; 1 new open — IPv6 literal not idempotent in normalizeHost so NEVER on IPv6 ignored; commits 43f6d4a..3fe3f73)
    Task 1: minor (deferred): sequence stop matches "Not allowed on " by string prefix; deleteSiteRule does not normalise host.
    Task 1: fix round 2/5 (2 addressed; 1 new open — whole-string colon count nulls userinfo/port+path inputs; commits 3fe3f73..2febf01)
    Task 1: minor (→ final review): unknown/unparseable host falls back to capability tier rather than failing closed.
    Task 1: fix round 3/5 (1 addressed, 0 open; commits 2febf01..8b82df6)
    Task 1: complete (commits 72aa743..8b82df6, review clean after 3 fix rounds)
    Task 1: minor (→ final review): doubled trailing dot / invalid port normalise to null (unknown host → capability tier).
    Task 2: dispatched (base 8b82df6)
    Task 2: implementer DONE_WITH_CONCERNS dafd1c9 (369 tests, 0 lint); concerns carried to Task 3/4 notes; review dispatched
    Task 2 review (opus): Needs fixes — I1 page.js label falls back to el.value for cc-*/unlabelled fields (leaks typed card numbers/OTPs to the model); I2 page can predefine window.__stillwater and spoof url/title/elements/action results; I3 cross-host form POST leaves before the gate (fix with shouldInterceptRequest main-frame block).
    Task 2: minor (deferred): end() swallows profile delete failure (sweep in start()); profile set before factory; gate coroutine per redirect (coalesce); click refuses focus on password fields with owner message; stray blank line; no test for delete throwing.
    Task 2: fix round 1 implemented 72ffa10 (372 tests); re-review lost to container restart and re-dispatched
    Task 2: fix round 1/5 re-review (I1, I2, I3 + extras addressed; 1 new open — owner cross-host form POSTs always dropped/re-sent as GET; commits dafd1c9..72ffa10)
      Ruling: residual DOM-patching risk accepted — in-page needsOwner protects benign pages only; real protection is approvals showing text+host and the assistant never holding secrets; add Kotlin-side needsOwner check as defence in depth — cost if wrong: a hostile page could get the assistant to type into a disguised field (it could already fake a plain text field).
    Task 2: (→ Task 3) after a click that triggers a gated cross-host navigation, tell the model "navigation awaiting approval/blocked", not "nothing happened".
    Task 2: minor (deferred): backstop re-load adds a history entry instead of moving through history; contenteditable inside a <label> could leak typed text via innerText.
    Owner instruction: once the browser-use plan is complete (incl. final review), merge ccr-30297095-de9p3e onto main (owner wants to update the app; push to main authorized for that merge).
    Task 2: fix round 2/5 (4 addressed; 1 new open — after hand-back, state.url/elements lag the committed document so the assistant can act on a host Task 3 never checked; handed to Codex; commits 72ffa10..093851b)
    Task 2: minor (open, for Codex): timeout/stopped errors swallowed into "stale"/empty snapshot; hand-back during an in-flight owner POST reloads it as GET; planted id 1000000 forces id churn.
    Task 2: fix round 3 dispatched (stale state after hand-back + 3 minors); currentHost() for Task 3
    Task 2: fix round 3 implemented (5cbff30, ce9ceae; 385 tests); PageTracker, currentHost(), elements(); re-review dispatched
    Task 2: fix round 3/5 (host half + 3 minors addressed; open: onPageFinished background snapshot marks the page "seen" so old ids match a new page; ownerNavigation flag can stick true (set before decision); elements() does not call assistantActing(); commits 093851b..ce9ceae)
    Task 2: minor (follow-up): per-document random token in page.js to refuse act on a new document.
    Task 2: fix round 4 dispatched to a fresh implementer (opus).
