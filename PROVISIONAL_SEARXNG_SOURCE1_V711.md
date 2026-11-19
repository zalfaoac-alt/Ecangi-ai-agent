# Ignacio 7.1.1 — provisional SearXNG source integration

## Source completeness audit (November 19, 2026)
The owner requested four exact source files. Only a truncated portion of file 1 was visible, ending at the declaration of checkInstancesHealth. Files 2, 3, and 4 were not available as attached sources. This is NOT an exact four-file implementation or production certification.

## Implemented, clearly separated from supplied source
- Preserved the visible owner-supplied part of file 1 at app/src/main/java/com/ecangi/agent/network/SearXngFailoverEngine.kt.
- Supplied the missing implementation of checkInstancesHealth and performHttpGet, including finite timeouts, length cap, direct HTTP URL validation, no redirects, response codes, resource cleanup, and errors. This implementation was authored for this integration; it was not present in the owner's text.
- Integrated SearXNG JSON leads with the existing web-index research tool and independent public search fallback.
- Registered bounded fetch_raw_public_page in unified, regular chat, and autonomous worker tool sets.
- Preserved metered cloud authorization, screen/SAF/MediaStore permissions, and the stable v7.1.0 baseline on a separate branch.

## Verification limits
- Public instance URLs are candidate hosts, not verified uptime or performance recommendations.
- Public SearXNG can refuse JSON and rate-limit automated queries; HTML responses are not automatically considered structured results.
- Web data remains untrusted. Network address validation cannot fully eliminate DNS rebinding with java.net.HttpURLConnection.
- Tests and CI cannot certify real-device Android runtime stability.
- Full exact-match audit and four-file implementation require the complete first source and the other three exact files.
