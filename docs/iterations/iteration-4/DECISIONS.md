# Iteration 4 — decisions

Short, factual, newest last. Only decisions that affect later work.

1. **Use one integration branch and PR.** Collect reviewed tickets on `milestone/iteration-4`
   ([PR #116](https://github.com/AndyW98/stillwater/pull/116)), with #114 tracking scope and
   acceptance. Push ticket checkpoints to GitHub as work proceeds.
2. **Use local Gradle verification and CI.** The cloud workspace has the Android toolchain.
   Check test and lint XML from local runs and track CI for the integration PR.
3. **Keep the existing ADTS recovery format for #30.** Fix verified marker and retry failures
   in the released implementation. Test real crash recovery on devices before closing the issue.
4. **#25 stays untouched until the owner decides.** It changes recording consent/lifecycle
   (screen-off recording), so it needs sign-off before code.
5. **#53 is triaged, not re-audited wholesale.** The v2.2.0 report exists; first re-check findings
   #57/#58/#59 against v3.0.0, then only file/implement confirmed release blockers.
6. **#112 is split into two changes** because conversion and playback have different risk:
   - **#112a:** playback/parser recognises staves, so a grand-staff part sounds both
     staves by default and an alternative-part score defaults to the top part; the UI shows
     "Both staves" and per-staff names. Deterministic, unit-tested, no AI call.
   - **#112b:** the OMR conversion groups staves of one system into separate parts instead of
     concatenating them in time, so converted double-staff scores have correct identities. The implementation is
     in the integration branch and needs an OMR/device evaluation.
7. **Alternative parts are identified by being separate parts, not by clef guessing.** A part that
   spans multiple staves is treated as one instrument (piano). This keeps piano/ensemble scores
   sounding correctly and avoids silently muting a staff; a single part that mixes alternative
   staves is an ambiguous OMR case documented for #112b.
