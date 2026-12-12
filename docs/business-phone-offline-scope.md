# Item 5: offline Android business foundation

This is an isolated phone-side code foundation. It has no production UI, worker, network transport, business account link, or external action path.

- **5.1, partial:** local business IDs, display and optional legal names, type, supported locale/register, time zone, currency, opening hours, status; explicit Meta/WABA/phone numbers and IDs. A provider phone ID and its canonical display number cannot be registered under another business. Meta account IDs can be shared. E.164 is checked for syntax only, not assignment. The offline store never grants Verified status.
- **5.2, partial:** a separate encrypted catalog per registered business; products/services, variants, prices as integer minor units and currency, stock, descriptions, and delivery/refund/payment/warranty/booking policy text. Mismatched or malformed tenant records are refused, not overwritten.
- **Storage:** private Android no-backup path, existing DeviceKey and SecureJson codec with mandatory sealed data, an atomic replacement, and exact readback. Bounded files and catalogs, not an unlimited production registry; no data migration or recovery flow is implemented. Unit tests use a memory backend, not Android Keystore.
- **Not implemented:** provider verification, account secrets setup, actual account linking or actions, per-account access controls after linking, product images or lists, knowledge/FAQ/tone/forbidden topics, customers/opt-in, threads/time/state/cost, menu/localized content/import, business backup or phone transfer, sync protocol or Worker interoperability, account UI, or other item 5 requirements. An Android-only encryption/rejection test is included but is not a device receipt by itself.

No customer data or credentials are used. The models are not reachable from live execution until explicit integration and acceptance are done.
