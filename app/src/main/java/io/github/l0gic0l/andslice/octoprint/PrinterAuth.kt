package io.github.l0gic0l.andslice.octoprint

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Signs what the app asks of a printer: with the API key as it is, or, for a printer that asked for it
 * ([challenge]), with HTTP Digest, which is how PrusaLink checks the password its screen shows.
 */
object PrinterAuth {
    /** PrusaLink's user name, unless the key is given as "name:password". */
    const val USER = "maker"

    private class Challenge(val realm: String, val nonce: String, val opaque: String?, val qop: Boolean, val algorithm: String?) {
        val count = AtomicInteger()
    }

    private val challenges = ConcurrentHashMap<String, Challenge>()

    /** One connection to [url], signed; a camera or picture that needs a new signature gets one. */
    fun open(url: String, key: String): HttpURLConnection {
        val first = connect(url, key)
        if (!signs(first.url, key) || first.responseCode != HttpURLConnection.HTTP_UNAUTHORIZED) return first
        first.disconnect()
        challenge(origin(first.url), key)
        return connect(url, key)
    }

    private fun connect(url: String, key: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 5_000
        readTimeout = 10_000
        sign(this, key)
    }

    /** Call it when the method is set and before the connection opens. */
    fun sign(connection: HttpURLConnection, key: String) {
        val challenge = challenges[id(origin(connection.url), key)]
        when {
            challenge != null -> connection.setRequestProperty("Authorization", digest(challenge, connection.requestMethod, connection.url.file.ifEmpty { "/" }, key))
            key.isNotEmpty() -> connection.setRequestProperty("X-Api-Key", key)
        }
    }

    /** Whether requests to the server of [url] are signed with the password. */
    fun signs(url: URL, key: String) = challenges.containsKey(id(origin(url), key))

    /** Sends the plain key again, after the password was refused. */
    fun forget(baseUrl: String, key: String) {
        challenges.remove(id(origin(URL(baseUrl)), key))
    }

    /** Asks the server at [baseUrl] how it wants the password; false when it does not ask for Digest. */
    fun challenge(baseUrl: String, key: String): Boolean {
        val connection = URL("$baseUrl/api/version").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 10_000
            if (connection.responseCode != HttpURLConnection.HTTP_UNAUTHORIZED) return false
            val offers = connection.headerFields.entries.filter { it.key.equals("WWW-Authenticate", true) }.flatMap { it.value }
            val challenge = offers.firstNotNullOfOrNull(::parse) ?: return false
            challenges[id(origin(connection.url), key)] = challenge
            return true
        } catch (e: IOException) {
            return false
        } finally {
            connection.disconnect()
        }
    }

    /** User name and password for a [key], as a sign-in form wants them. */
    fun signIn(key: String): Pair<String, String> =
        if (':' in key) key.substringBefore(':') to key.substringAfter(':') else USER to key

    private fun parse(header: String): Challenge? {
        if (!header.trimStart().startsWith("Digest", true)) return null
        val fields = FIELD.findAll(header).associate { it.groupValues[1].lowercase() to it.groupValues[2].ifEmpty { it.groupValues[3] } }
        val algorithm = fields["algorithm"]
        if (algorithm != null && !algorithm.equals("MD5", true)) return null
        val nonce = fields["nonce"] ?: return null
        val qop = fields["qop"]?.split(',')?.any { it.trim().equals("auth", true) } ?: false
        return Challenge(fields["realm"].orEmpty(), nonce, fields["opaque"], qop, algorithm)
    }

    private fun digest(c: Challenge, method: String, uri: String, key: String): String {
        val (user, password) = signIn(key)
        val secret = md5("$user:${c.realm}:$password")
        val request = md5("$method:$uri")
        val parts = mutableListOf("username=\"$user\"", "realm=\"${c.realm}\"", "nonce=\"${c.nonce}\"", "uri=\"$uri\"")
        if (c.qop) {
            val count = "%08x".format(c.count.incrementAndGet())
            val own = UUID.randomUUID().toString().replace("-", "")
            parts += listOf("qop=auth", "nc=$count", "cnonce=\"$own\"", "response=\"${md5("$secret:${c.nonce}:$count:$own:auth:$request")}\"")
        } else {
            parts += "response=\"${md5("$secret:${c.nonce}:$request")}\""
        }
        c.algorithm?.let { parts += "algorithm=$it" }
        c.opaque?.let { parts += "opaque=\"$it\"" }
        return "Digest " + parts.joinToString(", ")
    }

    private fun md5(text: String) = MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun origin(url: URL) = "${url.protocol}://${url.authority}"

    private fun id(origin: String, key: String) = "$origin $key"

    private val FIELD = Regex("""(\w+)=(?:"([^"]*)"|([^\s,"]+))""")
}
