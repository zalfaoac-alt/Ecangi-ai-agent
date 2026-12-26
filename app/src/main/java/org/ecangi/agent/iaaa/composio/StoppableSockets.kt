package org.ecangi.agent.iaaa.composio

import java.net.InetAddress
import java.net.Socket
import javax.net.ssl.SSLSocketFactory

/**
 * The phone's own encrypted sockets, known to the request that opens them, so that Stop closes a mail connection at
 * once instead of waiting for the server. Certificates and host names are checked exactly as without it.
 */
internal class StoppableSockets(
    private val sockets: SSLSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
) : SSLSocketFactory() {
    private fun known(socket: Socket): Socket = socket.also(ComposioCalls::opened)

    override fun createSocket(): Socket = known(sockets.createSocket())
    override fun createSocket(host: String?, port: Int): Socket = known(sockets.createSocket(host, port))
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        known(sockets.createSocket(host, port, localHost, localPort))
    override fun createSocket(host: InetAddress?, port: Int): Socket = known(sockets.createSocket(host, port))
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        known(sockets.createSocket(address, port, localAddress, localPort))
    override fun createSocket(socket: Socket?, host: String?, port: Int, autoClose: Boolean): Socket =
        known(sockets.createSocket(socket, host, port, autoClose))
    override fun getDefaultCipherSuites(): Array<String> = sockets.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = sockets.supportedCipherSuites
}
