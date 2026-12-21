# DeepSeek pricing vs SpendMeter — cost evidence (candidate bcfa8855)

Official reference: https://api-docs.deepseek.com/quick_start/pricing
Retrieved 2026-12-21 (raw HTML, unmodified): deepseek_pricing_page_raw_2026-12-21.html  SHA-256 6e125bc1b2492bb43c6b0457339500964e2023c845b162962ebf1f3cd6b201f3
Readable text extracted from it: deepseek_pricing_page_text_2026-12-21.txt

## Official prices (USD per 1M tokens) vs SpendMeter.kt lines 27-28
| Model | Item | Off-peak page | Off-peak code | Peak page | Peak code |
|---|---|---|---|---|---|
| deepseek-flash | cache hit | 0.003 | 0.003 | 0.006 | 0.006 |
| deepseek-flash | cache miss | 0.15 | 0.15 | 0.30 | 0.30 |
| deepseek-flash | output | 0.60 | 0.60 | 1.20 | 1.20 |
| deepseek-v4-pro | cache hit | 0.022 | 0.022 | 0.044 | 0.044 |
| deepseek-v4-pro | cache miss | 0.66 | 0.66 | 1.32 | 1.32 |
| deepseek-v4-pro | output | 1.98 | 1.98 | 3.96 | 3.96 |
All 12 values match.

## Peak window
Page: peak 01:00-04:00 and 06:00-10:00 UTC, Monday-Friday, excluding Chinese public holidays; off-peak = half price.
Code (SpendMeter.kt 34-38): weekend -> off-peak; hour in 1..3 or 6..9 UTC -> peak. Matches, except holidays (not modelled; documented lines 31-32; effect = overstate, never understate).

## Calculation chain
- SpendMeter.costMicros (48-53): tokens x rate / 1M, cache hits capped to prompt tokens; unknown model -> null (never free).
- Store.record (80-89): null cost marks the day and month "unknown".
- OvernightRunner.spent(): null when unknown or day rollover -> MorningBrief prints "unknown (a reply had no price data)".
- MorningBrief: labels the figure "Estimated DeepSeek cost ... (estimate from token counts at DeepSeek's published prices ...; web search and other providers not included)" — never presented as an actual bill.
- Covered by tests: MorningBriefTest (3), OvernightModuleTest.aStopReadsNoSwitchAndAnIncompletelyPricedDayHasNoCost, OvernightRunnerTest (see 2_PHASE10_48_TESTS_RESULTS.md).

## Residuals (recorded, not changed — evidence-only order)
1. Chinese public holidays not modelled (overstates only).
2. Page says legacy name deepseek-v4-flash is billed at Flash price; SpendMeter.family() returns null for it -> cost shown as "unknown" (no understatement).
3. SpendMeter maps deepseek-chat / deepseek-reasoner to the Flash family (line 43); these names are not on the page — their price is NOT VERIFIED.

## Source files at bcfa8855 (source_at_bcfa8855/; git blob SHA-1 verified equal to GitHub)
- MorningBrief.kt  SHA-256 11bde46bb9f4427d1515f4d2f79183748c4b52191c5de86d2397cdfda3b6394f
- OvernightModule.kt  SHA-256 d835644a7da4cce47ca51ef096dc4e55d43585bd20ddf210a9bcc64845393a72
- OvernightRunner.kt  SHA-256 367e74201332be2ee263252bbfc93457fdf65d358e5dc5b52a1b82bc821881ee
- SpendMeter.kt  SHA-256 dc66bd7e85acb6e774986794fa92ee759cc5e401dff151d657136d9a9686961c
git blobs: SpendMeter.kt 18ff1776..., MorningBrief.kt 30f0f2f3..., OvernightModule.kt 9720c4d8..., OvernightRunner.kt 55e17c26...
