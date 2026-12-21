# Engineering rationale: floor change for phase12-learning

Measured on code commit c042b71c (CI run 50760981339, artifact quality-ratchet-evidence, id 17419624040; detekt.xml sha256
cddaabc56a685cad2f17bc6dadd878750cd7fe6dc4bc0971e2871226f515fbc6, reportDebug.xml sha256
dc308f96f75c5fc58c2c4affa1d9e83523be05df60cfa8156fb0513fb75fbee5). Every number below is computed from that
artifact's original XML and from the floor file of the branch base (e6c9214c, remove-voice); none is typed by hand.

History: measured first on 575b79d2 (run 50689390991), then on 14967a30 (run 50690583077, artifact 17392291778).
Run 50690583077 itself failed with "Kover :app LINE denominator differs from the reviewed module": the floor then in
force had been measured on 575b79d2 (20746 lines) and 14967a30 had added the deep-research lessons argument (20756);
the ratchet requires the floor's denominator to equal the measured one, so the floor was re-measured from that run's
own artifact. The same happened on run 50760981339 (BRANCH denominator) after the verification fix; this file is from it.

| Measure | Base floor (e6c9214c) | New floor |
| --- | --- | --- |
| Kover :app LINE | 13969/20691 (67.5124%) | 14027/20756 (67.5805%) |
| Kover :app BRANCH | 13357/23045 (57.9605%) | 13419/23129 (58.0181%) |
| Detekt total | 6075 | 6065 (-10) |

Integer checks used by quality_ratchet.compare (covered_new x total_base >= covered_base x total_new):
- LINE: 14027 x 20691 = 290232657 >= 13969 x 20756 = 289940564
- BRANCH: 13419 x 23045 = 309240855 >= 13357 x 23129 = 308934053

Detekt findings by rule that changed (all down):

| Rule | Before | After | Change |
| --- | --- | --- | --- |
| MagicNumber | 1147 | 1144 | -3 |
| MaxLineLength | 3737 | 3730 | -7 |

No rule rose, no finding was hidden, no rule was suppressed, no Detekt baseline file was added.
Limitation: written by Claude, who also wrote the code; an independent audit (GPT) is required before the phase is closed.
