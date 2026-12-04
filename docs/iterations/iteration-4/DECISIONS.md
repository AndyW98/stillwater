# Iteration 4 — decisions

Short, factual, newest last. Only decisions that affect later work.

1. **#114 is a tracking hub, not a milestone.** Do not create a duplicate GitHub milestone or
   reuse the older `iteration:4-advanced-musician-tools` label; keep the issue checkboxes as the
   status source.
2. **Verify with CI, not locally.** This machine has no JDK/Android SDK, so Gradle cannot run.
   A test result is only "passed" when the GitHub Actions run for the pushed branch says so.
   Local static checks (`git diff --check`, grep, file review) are used before pushing.
3. **#30 is not re-implemented.** Crash-safe recording shipped in v2.12.0 (ADTS + `.take` marker,
   recovery on launch). Remaining work is device evidence and closing the issue; do not rewrite it.
4. **#25 stays untouched until the owner decides.** It changes recording consent/lifecycle
   (screen-off recording), so it needs sign-off before code.
5. **#53 is triaged, not re-audited wholesale.** The v2.2.0 report exists; first re-check findings
   #57/#58/#59 against v3.0.0, then only file/implement confirmed release blockers.
6. **#112 is split into two changes** because conversion and playback have different risk:
   - **#112a (this branch):** playback/parser recognises staves, so a grand-staff part sounds both
     staves by default and an alternative-part score defaults to the top part; the UI shows
     "Both staves" and per-staff names. Deterministic, unit-tested, no AI call.
   - **#112b (next):** the OMR conversion groups staves of one system into separate parts instead of
     concatenating them in time, so converted double-staff scores have correct identities. Needs an
     OMR/device evaluation and is not started.
7. **Alternative parts are identified by being separate parts, not by clef guessing.** A part that
   spans multiple staves is treated as one instrument (piano). This keeps piano/ensemble scores
   sounding correctly and avoids silently muting a staff; a single part that mixes alternative
   staves is an ambiguous OMR case documented for #112b.
8. **No subagents were spawned for #112a.** The change is small and deterministic; doing it directly
   spends fewer model requests than a delegation packet and review.
