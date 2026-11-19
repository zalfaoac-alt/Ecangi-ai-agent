package org.ecangi.agent.gmail

/**
 * OAuth access tokens are deliberately process-memory only. Google Identity
 * Services manages the platform grant and obtains fresh short-lived tokens.
 * No Gmail credential is written to Room, preferences, logs or a cloud prompt.
 */
object GmailSession {
    private var token: String = ""
    private var issuedAtMs: Long = 0

    @Synchronized fun connect(accessToken: String) {
        require(accessToken.isNotBlank() && accessToken.length <= 8192)
        token = accessToken
        issuedAtMs = System.currentTimeMillis()
    }

    @Synchronized fun connected(): Boolean =
        token.isNotBlank() && (System.currentTimeMillis() - issuedAtMs) < 50 * 60 * 1000L

    @Synchronized fun bearer(): String {
        check(connected()) { "GMAIL_CONNECT_REQUIRED" }
        return token
    }

    @Synchronized fun disconnect() {
        token = ""
        issuedAtMs = 0
    }
}
