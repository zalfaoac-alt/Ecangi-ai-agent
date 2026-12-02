package org.ecangi.agent.iaaa.diag

import java.io.IOException
import java.net.SocketException

/**
 * A network connection dropped inside the Firebase library's own thread. The app does not own that thread, so
 * the drop is recorded and the process is kept alive; the live session reports that the connection is lost.
 */
internal object NetworkDrop {
    fun benign(threadName: String, error: Throwable): Boolean =
        threadName.startsWith("Firebase") &&
            generateSequence(error) { it.cause }.take(10).any { it is SocketException || it is IOException }
}
