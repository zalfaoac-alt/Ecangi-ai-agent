package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import java.io.IOException

object ModelTransportRetry {
    /** Retry transient transport errors; cancellation and non-transport failures are not retried. */
    suspend fun complete(provider: LLMProvider, messages: JSONArray, definitions: JSONArray, choice: String): ModelTurn {
        var attempt = 0
        while (true) {
            try {
                return provider.complete(messages, definitions, choice)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                attempt++
                if (attempt >= 3 || Regex("HTTP (400|401|403|404|422|429)").containsMatchIn(e.message.orEmpty()))
                    throw e
                delay(350L * attempt)
            }
        }
    }
}
