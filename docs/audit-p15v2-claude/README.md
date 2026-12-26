# Independent audit of phase 15 v2: scripts only, no production change
Paths are those of the audit machine. The metacog sources were compiled unchanged with Kotlin 2.0.21; `*.kt.txt` are the runners.
- `gen.py SEED N OUT` and `check.py`: random causal models (2 to 5 observed, 0 to 2 hidden variables). Truth by exact enumeration, twin worlds for ETT, NDE and NIE. Every returned range must contain the truth.
- `gen2.py SEED N OUT` and `check2.py`: graph criteria by path enumeration, deterministic counterfactuals by enumeration, contradictory facts by SciPy HiGHS.
- `type.py used|unused OUT [SHA]` and `score.py`: own typing of CLadder questions, direction from the words, shown percentages compared with the text. Fixed here before any unused question was opened.
- `Eng.kt.txt`, `Depth.kt.txt`: malformed replies, time limits, cancelling; run with org.json 20240303 and with the AOSP-derived com.vaadin.external.google:android-json.
