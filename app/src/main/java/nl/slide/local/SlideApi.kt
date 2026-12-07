package nl.slide.local

import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import org.json.JSONObject

data class Motor(val ip: String, val code: String, val name: String, val id: String = "",
                 val mounting: String = "Center", val inverted: Boolean = false) {
    fun convert(value: Double) = if (inverted) value else 1.0 - value
}

object SlideApi {
    private fun localAddress(ip: String): Boolean {
        val parts = ip.split('.').map { it.toIntOrNull() }
        if (parts.size != 4 || parts.any { it == null || it !in 0..255 } ||
            parts.joinToString(".") != ip) return false
        return parts[0] == 10 || (parts[0] == 192 && parts[1] == 168) ||
            (parts[0] == 172 && parts[1] in 16..31)
    }

    private fun md5(value: String) = MessageDigest.getInstance("MD5")
        .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun digest(header: String, path: String, code: String): String {
        require(header.startsWith("Digest ", true)) { "Unsupported authentication" }
        val fields = Regex("""(\w+)\s*=\s*"([^"]*)"""").findAll(header)
            .associate { it.groupValues[1].lowercase() to it.groupValues[2] }
        val realm = fields.getValue("realm")
        val nonce = fields.getValue("nonce")
        require(fields["qop"]?.split(',')?.any { it.trim() == "auth" } == true)
        val client = UUID.randomUUID().toString().replace("-", "")
        val hash = md5(listOf(md5("user:$realm:$code"), nonce, "00000001", client,
            "auth", md5("POST:$path")).joinToString(":"))
        return """Digest username="user", realm="$realm", nonce="$nonce", uri="$path", algorithm=MD5, qop=auth, nc=00000001, cnonce="$client", response="$hash"""".trim()
    }

    fun request(m: Motor, method: String, data: JSONObject? = null): JSONObject {
        require(localAddress(m.ip)) { "Enter a private LAN IPv4 address" }
        val path = "/rpc/Slide.$method"
        var authorization: String? = null
        repeat(2) {
            val connection = URL("http://" + m.ip + path).openConnection(Proxy.NO_PROXY) as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.requestMethod = "POST"
                connection.connectTimeout = 1800
                connection.readTimeout = 2500
                connection.doOutput = true
                val body = data?.toString()?.toByteArray() ?: byteArrayOf()
                connection.setFixedLengthStreamingMode(body.size)
                connection.setRequestProperty("Content-Type", "application/json")
                authorization?.let { connection.setRequestProperty("Authorization", it) }
                connection.outputStream.use { it.write(body) }
                val status = connection.responseCode
                if (status == 401 && authorization == null && m.code.isNotBlank()) {
                    authorization = digest(connection.getHeaderField("WWW-Authenticate").orEmpty(), path, m.code)
                } else {
                    check(status != 401) { "Check the printed device code" }
                    check(status == 200) { "Slide returned HTTP $status" }
                    val result = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                    check(!result.has("error") && (!result.has("response") ||
                        result.optString("response").equals("success", true))) { "Command rejected" }
                    return result
                }
            } finally { connection.disconnect() }
        }
        error("Authentication failed")
    }

    fun info(m: Motor): Pair<String, Double> {
        val info = request(m, "GetInfo")
        val id = info.getString("slide_id")
        require(id.isNotBlank() && (m.id.isEmpty() || m.id == id)) { "Motor identity changed" }
        val raw = info.getDouble("pos")
        require(raw.isFinite()) { "Position unavailable" }
        return id to raw.coerceIn(0.0, 1.0)
    }
}
