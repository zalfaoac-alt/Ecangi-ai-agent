# Engineering rationale: provider flexibility merged into the collecting branch

Dot's branch provider-free-first bf99d6cd on phase 3, 608de4fa. The same rules as before: no threshold lowered, no assertion
weakened, no wait extended, no test skipped, no gate script changed; the workflow files only list both sides' branch names.

Seven files conflicted and keep both sides: the backup carries learning and provider settings. One test, on a server outage,
gets the owner's question from the request context as its neighbours do, because Gemini sees only that question since phase 1.

Claude's audit of bf99d6cd (audit/claude-bf99d6cd-20261225, 2f336aba, run 51724736475: five tests failed), corrected here:
- PV-01: a streamed answer was thrown away when the service closed with an accounting chunk that repeats the ending, as
  OpenRouter documents. After the end an empty chunk is accepted; text, calls, another ending, refusals and errors are not.
- PV-02: a streamed tool call that ends with "stop", or comes whole without a number, was lost, as with Gemini. Whole and distinct
  calls are kept. A cut turn, an unfinished call, a repeated id or a mix of numbered and unnumbered calls never runs.
- PV-03: a free service that answered with a server error ended the turn although another free one was ready. It is held for a
  minute and the next free one is asked, never a paid one, also when his paid primary answered earlier in the run. An error inside
  a successful reply, a lost connection, a refusal and any paid service still end the turn.
- PV-04: provider storage that cannot be opened stopped the restore of all other memory. It is noted before the restore, left
  untouched, and named to him in the result; everything else is restored and verified. A storage that opens again before the
  check is asked for its entries, so nothing is reported as restored that is not there.

The merge lowered the measured ratios (run 51735872622: LINE 25634/36265, BRANCH 24327/38339), because Dot's branch had met an older,
lower floor. The floor was not lowered. The provider runtime, the key storage and the actions behind the provider screens had no JVM
test; they have now, over real requests to a local server. For that the five places that built the same connection share
ProviderWire, and two hooks for tests exist beside the existing model override: ProviderWire.detour and GroqKeyStore.testStorage.
Both are internal, restricted to tests by annotation, null in the app, and change nothing when null.

Measured by the official gate at 827c32c4591ffeb9b7f20591fec029d5039c2803 (run 51738268184), which stopped only at the denominators: LINE 26059/36266,
BRANCH 24634/38343, both ratios above phase 3; Detekt 6662 against 6667, no rule raised.
