package org.ecangi.agent.gmail

/**
 * OAuth access tokens are deliberately process-memory only. Google Identity
 * Services manages the platform grant and obtains fresh short-lived tokens.
 * No Gmail credential is written to Room, preferences, logs or a cloud prompt.
 */
object GmailSession {
    private var token: String = ""
    private var issuedAtMs: Long = 0
    private var accountEmail: String = ""

    @Synchronized fun connect(accessToken: String) {
        require(accessToken.isNotBlank() && accessToken.length <= 8192)
        token = accessToken
        issuedAtMs = System.currentTimeMillis()
        accountEmail = ""
    }

    @Synchronized fun markVerifiedAccount(email: String) {
        require(email.matches(Regex("[^\\s@]{1,100}@[^\\s@]{1,180}")))
        accountEmail = email
    }

    @Synchronized fun account(): String = if (connected()) accountEmail else ""

    @Synchronized private fun active(): Boolean =
        token.isNotBlank() && (System.currentTimeMillis() - issuedAtMs) < 50 * 60 * 1000L

    @Synchronized fun connected(): Boolean = active() && accountEmail.isNotBlank()

    @Synchronized fun bearer(): String {
        check(active()) { "GMAIL_CONNECT_REQUIRED" }
        return token
    }

    @Synchronized fun disconnect() {
        token = ""
        issuedAtMs = 0
        accountEmail = ""
    }
}
