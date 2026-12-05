# Post-aadc audit snapshot

- Production source under review: `ef3b6d09c6c1f3c703a9334c8e70addb6666d3fe`, 16 commits ahead of `aadc6ae1`. No production source changed.
- Claude's fixtures are copied unchanged from `b58d7d4e40ee8911e6eeb9028ab9b461622ac95c`. Run 47519314208, verified via JUnit archives 15932434247 and 15932652830: 43 pass, one failure on each API. The repeated-yes case failed; a fresh explicit same-time request passed.
- Production correction `b5243eed72643b1f711c4743787348ab9541ee4a` is in the reviewed ancestry; alarm source and targeted test unchanged since. Unit JUnit 15930742420: 1,278 pass, one live exam not run. The exact JUnit of Android run 47520573551 at ancestor `bf3792e7` showed 11/11 without skips on API 34 and 35, including both alarm and two approval workspace cases.
- Latest production build 47521887338 stopped on Maven HTTP 429 during test dependencies; no JUnit. Neither a test pass nor a behavior failure.
- This branch adds audit fixtures and test wiring only. Offline emulator; JUnit only, no APK publication, no live model. No verification of the Toast text or cause of previous UI timeout; no real clock app or handset proof. Current-head dynamic audit and full static review are not yet complete.
