# Eagle on older Android versions

Minimum supported target set by the owner: Android 11 (API 30). The priority gate remains API 34 and 35. The historical API 26–29 findings below are retained as regression evidence, not a claim of current support:

| Versions | What the phone does | In Eagle |
|---|---|---|
| API 26 to 28 | The key store, given more than 128 KB at once, returns the first and last part and drops the middle. A long chat history was sealed cut short and could not be opened again. Corrected by Android in API 29. | `MemoryCrypto.whole` works in 32 KB pieces and checks the length. |
| API 26, 27 | The PDF engine never forgets an error: after one refused file every sound one is refused, closed twice, and Eagle crashes. Corrected by Android in API 28. | `PhonePdf` is the only place that opens the reader; there a file is first read by the reader inside Eagle. |
| API 26 | Damage found while a database is opened is reported inside another error, and no handler is asked. | `SqliteVault.corrupt` |
| API 26 to 28 | No owned folder in the shared gallery. | Copying or editing a photo answers UNSUPPORTED. Full support is not built: the owner decides. |

Not possible on the API 26 emulator: switching its network off (`OfflineDeviceTest` runs from API 29).
Not run at all: API 27 to 29 and 31 to 33.
