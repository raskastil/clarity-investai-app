package ru.investnavigator.backend.auth.full

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class AccountEmailPurpose { VERIFY, RESET }

fun interface AccountMailer {
    fun send(to: String, purpose: AccountEmailPurpose, token: String)
}

enum class SmtpSecurity { STARTTLS, TLS, PLAIN }

class SmtpAccountConfig(
    val host: String,
    val port: Int,
    val from: String,
    val security: SmtpSecurity = SmtpSecurity.STARTTLS,
    val username: String? = null,
    val password: String? = null,
) {
    init {
        require(host.isNotBlank() && port in 1..65535 && isMailbox(from)) { "Invalid SMTP transport configuration" }
        require((username == null) == (password == null)) { "SMTP authentication requires both credentials" }
        require(username == null || security != SmtpSecurity.PLAIN) { "SMTP authentication requires TLS" }
        require(username?.contains('\u0000') != true && password?.contains('\u0000') != true) {
            "Invalid SMTP credentials"
        }
    }
}

internal fun isMailbox(value: String): Boolean {
    if (value.length > 254) return false
    val split = value.split('@')
    if (split.size != 2) return false
    val (local, domain) = split
    return local.length in 1..64 && local.split('.').all { mailboxAtom.matches(it) } &&
        domain.split('.').let { labels -> labels.size >= 2 && labels.all { mailboxDomain.matches(it) } }
}

private val mailboxAtom = Regex("[A-Za-z0-9!#\$%&'*+/=?^_`{|}~-]+")
private val mailboxDomain = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")

class SmtpAccountMailer(private val config: SmtpAccountConfig) : AccountMailer {
    override fun send(to: String, purpose: AccountEmailPurpose, token: String) {
        require(isMailbox(to) && AccountSecrets.tokenDigest(token) != null)
        Socket().use { socket ->
            socket.connect(InetSocketAddress(config.host, config.port), 5_000)
            socket.soTimeout = 5_000
            when (config.security) {
                SmtpSecurity.TLS -> tls(socket).use { deliver(SmtpConnection(it), true, to, purpose, token) }
                SmtpSecurity.STARTTLS -> {
                    val plain = SmtpConnection(socket)
                    plain.expect(220)
                    plain.command("EHLO invest-navigator", 250)
                    plain.command("STARTTLS", 220)
                    tls(socket).use { deliver(SmtpConnection(it), false, to, purpose, token) }
                }
                SmtpSecurity.PLAIN -> deliver(SmtpConnection(socket), true, to, purpose, token)
            }
        }
    }

    private fun tls(socket: Socket): SSLSocket {
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val secured = factory.createSocket(socket, config.host, config.port, true) as SSLSocket
        secured.sslParameters = secured.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        secured.startHandshake()
        return secured
    }

    private fun deliver(
        connection: SmtpConnection,
        readGreeting: Boolean,
        to: String,
        purpose: AccountEmailPurpose,
        token: String,
    ) {
        if (readGreeting) connection.expect(220)
        connection.command("EHLO invest-navigator", 250)
        config.username?.let { username ->
            val credentials = "\u0000$username\u0000${config.password}".toByteArray(Charsets.UTF_8)
            try {
                connection.command("AUTH PLAIN ${Base64.getEncoder().encodeToString(credentials)}", 235)
            } finally {
                credentials.fill(0)
            }
        }
        connection.command("MAIL FROM:<${config.from}>", 250)
        connection.command("RCPT TO:<$to>", 250, 251)
        connection.command("DATA", 354)
        val (subject, instruction) = when (purpose) {
            AccountEmailPurpose.VERIFY -> "Подтвердите почту Clarity" to "подтвердить почту"
            AccountEmailPurpose.RESET -> "Сброс пароля Clarity" to "сбросить пароль"
        }
        val encodedSubject = Base64.getEncoder().encodeToString(subject.toByteArray(Charsets.UTF_8))
        val body = "Введите этот код в Clarity, чтобы $instruction:\r\n$token\r\n"
        val encodedBody = Base64.getMimeEncoder(76, "\r\n".toByteArray(Charsets.US_ASCII))
            .encodeToString(body.toByteArray(Charsets.UTF_8))
        connection.command(
            "From: <${config.from}>\r\nTo: <$to>\r\nSubject: =?UTF-8?B?$encodedSubject?=\r\n" +
                "MIME-Version: 1.0\r\nContent-Type: text/plain; charset=UTF-8\r\n" +
                "Content-Transfer-Encoding: base64\r\n\r\n$encodedBody\r\n.",
            250,
        )
        // A successful DATA response is the delivery boundary even if the peer closes on QUIT.
        runCatching { connection.command("QUIT", 221) }
    }

    private class SmtpConnection(socket: Socket) {
        private val input = BufferedInputStream(socket.getInputStream())
        private val output = BufferedOutputStream(socket.getOutputStream())

        fun command(value: String, vararg codes: Int) {
            output.write(value.toByteArray(Charsets.US_ASCII))
            output.write("\r\n".toByteArray(Charsets.US_ASCII))
            output.flush()
            expect(*codes)
        }

        fun expect(vararg codes: Int) {
            repeat(64) {
                val line = readLine()
                if (line.length < 4 || (line.take(3).toIntOrNull() ?: -1) !in codes) throw IOException("SMTP rejected the operation")
                when (line[3]) {
                    ' ' -> return
                    '-' -> Unit
                    else -> throw IOException("Invalid SMTP response")
                }
            }
            throw IOException("SMTP response exceeds the line limit")
        }

        private fun readLine(): String = buildString {
            while (length < 2048) {
                when (val byte = input.read()) {
                    -1 -> throw IOException("SMTP peer closed the connection")
                    '\n'.code -> return@buildString
                    '\r'.code -> Unit
                    else -> append(byte.toChar())
                }
            }
            throw IOException("SMTP response exceeds the size limit")
        }
    }
}
