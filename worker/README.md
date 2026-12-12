# Eagle Business: offline Worker core

Run locally with Node 24: `node --test worker/*.test.ts`. This branch contains no live account, deployment configuration, webhook registration, provider key, phone number, or outbound production transport. The Worker-style `createWorker(config).fetch(request)` accepts injected, trusted configuration; tests inject a fake cloud transport. The D1 driver uses native D1 operation shapes and is verified offline against the same SQL in SQLite. Hosted D1 was not tested.

## Policy and boundaries

* Map each Meta `phone_number_id` to an explicitly provisioned business before processing messages. Verify the GET webhook challenge token and POST HMAC-SHA256 over original request bytes before interpreting the envelope. Reject unknown mappings. Never infer business or sender from customer prose. Each business has its own distinct 256-bit phone-held key and encrypted database row; do not put phone keys in source or logs.
* Automatic replies cover only a structured `price:<sku>` WhatsApp interactive button with price replies enabled in the last authenticated business snapshot. The label, price, and currency come from that snapshot. Free text, ungrounded SKU, no snapshot, or paused budget enters owner review, without an automatic reply. This conservatively includes discounts, off-list items, refunds, order commitments, disputes, threats, and regulated questions without attempting keyword classification.
* Owner commands use authenticated, encrypted sync. The snapshot itself is independently HMAC-signed and updated only to a newer revision. A paused budget blocks new dispatch even for an approved or edited reply; decline stays available. This is an explicit pause gate, not a spend-cap calculation or live billing meter. The pulled cost list contains only amounts supplied with accepted receipts; absent amount remains null.
* Reserve the exact inbound message ID and persist `OUTCOME_UNKNOWN` before transport. No retry from an uncertain result. `ACCEPTED_BY_TRANSPORT` reflects a valid fake transport status and ID, not delivery/read confirmation. No outbound side effect has been tested live. A send already handed to the transport cannot be revoked by a concurrent pause.
* Bounded initial storage is 512 messages per tenant; it back-pressures without dropping the encrypted state. Production retention/export, reconciliation of unknown outcomes, freshness policy, rate limits, key provisioning/rotation, and operational controls are out of scope for this offline core.

## Phone wire format

`POST /sync/{businessId}` uses JSON `{v:1,iv,data}` with lowercase hex 12-byte random IV and AES-GCM ciphertext plus tag. Derive 256-bit AES-GCM key with HKDF-SHA256, UTF-8 salt `eagle-business-v1`, info UTF-8 compact JSON `["eagle-business-v1", businessId, "encryption"]`. Associated data is compact JSON of the same first two items plus purpose `request` or `response`. Storage purpose is `database` and cannot be opened with sync direction. Keep one strictly increasing positive integer `seq` per business across phone restarts.

Decrypted request forms:

* `{kind:"snapshot",seq,snapshot:{revision,paused,priceReplies,products:[{sku,label,currency,minor}]},signature}`. `minor` is an integer in minor currency units. Signature is lowercase hex HMAC-SHA256 with the business phone key over UTF-8 canonical compact JSON of `["eagle-business-v1","snapshot",businessId,snapshot]` (recursively sort object keys; array order unchanged).
* `{kind:"pull",seq}` returns snapshot revision, thread messages, open escalations, full structural receipts, and costs with known amounts only.
* `{kind:"review",seq,id,decision:"approve"|"edit"|"decline",text?}` reviews exactly one incoming ID in the authenticated tenant. Submit exact owner-approved text for approve/edit; decline sends nothing. A completed/unknown action cannot be resubmitted.

Successful responses are sealed with purpose `response`; failure responses provide an HTTP status only and carry no tenant/customer details. This describes the tested Worker endpoint. Interoperability with an Android phone client was not verified.
