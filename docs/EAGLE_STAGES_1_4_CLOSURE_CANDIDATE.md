# EAGLE stages 1–4: corrective candidate

This isolated branch starts at `ed66a521d1b214aeec03afc4d28f50ccf32434cd`. It is not a merge
or a declaration of closure. A result from an older branch is not evidence for this candidate.

## Baseline evidence reproduced independently

- Planner workflow 47322134831, artifact 15837350915: 486 valid IDs and 486 model plans.
  Running the unchanged score_fair_v2 against private existing v2/v3 keys found five
  plan-level failures (C05), 481 unproven and no fully evidenced pass. No keys are committed here.
  These five rows asked for clarification rather than acknowledging the current-report override.
- Effects workflow 47322135000, artifact 15837106263: 162 status-ok records, but 92 distinct
  executions, 70 reused, and no full on-device trace. G07 was one refused-approval test:
  WhatsApp → Sam, preview "Agenda attached"; no monitored launch. The 72-case copy is not a rerun.
  This proves a preview, not sending, recipient resolution inside WhatsApp, or effect completion.

## Release limits

1. Preserve fresh exact recipient/message approval and avoid elevating prior assistant quotes into
   system authority. Turn-scoped plans must not leak to another turn with the same text. Fine-grained
   task criteria and a unified approval contract still need independent end-to-end evidence.
2. Test cancellation before effects, in-flight uncertain writes, and a late answer after Stop.
   Treat any missing or skipped required named test as a gate failure, regardless of green build.
3. Test restored file behavior against every required format and Android target; a PDF structural
   receipt is not verified text. Android document-provider and physical handset tests are separate.
4. A single-goal deep research fast path must not skip the other goals of a compound request.
   Research completion fences do not by themselves prove citation entailment, durable research
   resumption or provider error taxonomy. Score genuine runtime separately from planner output.

Do not edit the Claude branch or main, publish an APK as a release, or call paid/live providers
to produce a false closure claim. Test with synthetic inputs, no credentials and no physical actions.
