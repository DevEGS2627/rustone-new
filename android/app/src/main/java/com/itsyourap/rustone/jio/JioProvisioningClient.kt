package com.itsyourap.rustone.jio

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.LinkProperties
import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/** Jio router provisioning client. TLS certificate bypass is scoped to private LAN router IPs only. */
class JioProvisioningClient(private val context: Context) {
    data class RouterLine(val host: String, val number: String, val serial: String, val routerMode: String)
    data class OtpChallenge(val host: String, val cookie: String, val maskedDestination: String?)
    data class SipCredentials(
        val router: String, val number: String, val username: String, val password: String,
        val homeDomain: String, val realm: String, val instanceUuid: String, val validitySeconds: Long?
    )

    private val prefs = context.getSharedPreferences("jio-device", Context.MODE_PRIVATE)
    private val hostname: String by lazy {
        prefs.getString("device_identity", null) ?: run {
            val suffix = ByteArray(4).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02X".format(it) }
            "RUSTONE-A23-$suffix".also { prefs.edit().putString("device_identity", it).apply() }
        }
    }

    fun discoverLine(): RouterLine {
        requireWifi()
        val candidates = linkedSetOf<String>()
        candidates += "jiofiber.local.html"
        gatewayIp()?.let { candidates += it }
        candidates += "192.168.29.1"
        candidates += "192.168.31.1"
        var lastError = "No JioAirFiber voice gateway found on this Wi-Fi network."
        for (host in candidates) {
            try {
                val response = request("http", host, 8080, "/request_account", null)
                if (response.first !in 200..299) { lastError = "$host returned HTTP ${response.first}"; continue }
                val json = JSONObject(response.second)
                val number = json.optString("msisdn").trim()
                if (number.isNotEmpty()) {
                    return RouterLine(host, number, json.optString("SerialNumber"), json.optString("mode"))
                }
                lastError = "$host responded but did not report an active voice line."
            } catch (e: Exception) { lastError = "$host: ${e.message ?: "not reachable"}" }
        }
        throw IllegalStateException(lastError)
    }

    /** Sends the one-time permanent-registration request. It does not submit an OTP. */
    fun beginPermanentPairing(host: String): OtpChallenge {
        requireKnownLocalRouter(host)
        val query = credentialsQuery(permanent = true, register = true, encode = false)
        val response = request("https", host, 8443, "/?$query", null)
        if (response.first !in 200..299) throw IllegalStateException("Router refused device registration (HTTP ${response.first}).")
        return OtpChallenge(host, response.third["set-cookie"].orEmpty().substringBefore(';'), response.third["x-amn"])
    }

    /** Verifies the OTP against the same local-router session that requested it. */
    fun verifyPermanentPairing(challenge: OtpChallenge, otp: String) {
        requireKnownLocalRouter(challenge.host)
        require(otp.isNotBlank() && otp.length in 4..8 && otp.all(Char::isDigit)) { "Enter the OTP digits sent by Jio." }
        val headers = if (challenge.cookie.isBlank()) emptyMap() else mapOf("Cookie" to challenge.cookie)
        val response = request("https", challenge.host, 8443, "/?OTP=${enc(otp)}", headers)
        if (response.first !in 200..299) throw IllegalStateException("Jio router did not accept the OTP (HTTP ${response.first}).")
    }

    /** Gets permanent SIP credentials after pairing; secrets are returned only to the caller. */
    fun fetchPermanentCredentials(line: RouterLine): SipCredentials {
        requireKnownLocalRouter(line.host)
        val query = credentialsQuery(permanent = true, register = false, encode = true)
        val response = request("https", line.host, 8443, "/?$query", null)
        if (response.first != 200) throw IllegalStateException("Router refused SIP provisioning (HTTP ${response.first}). Pair this device first.")
        return parseCredentials(line, response.second)
    }

    /** Check a previously paired device without sending another OTP. */
    fun checkExistingPairing(line: RouterLine): SipCredentials = fetchPermanentCredentials(line)

    private fun parseCredentials(line: RouterLine, xml: String): SipCredentials {
        val parser = Xml.newPullParser().apply { setInput(xml.reader()) }
        var username = ""; var password = ""; var domain = ""; var realm = ""; var instanceUuid = ""; var validity: Long? = null
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name.equals("parm", true)) {
                val name = parser.getAttributeValue(null, "name")?.lowercase().orEmpty()
                val value = parser.getAttributeValue(null, "value")?.trim().orEmpty()
                when (name) {
                    "username" -> username = value
                    "userpwd" -> password = value
                    "home_network_domain_name" -> domain = value
                    "realm" -> realm = value
                    "uuid_value" -> instanceUuid = value
                    "validity" -> validity = value.toLongOrNull()?.takeIf { it > 0 }
                }
            }
            event = parser.next()
        }
        require(username.isNotBlank() && password.isNotBlank() && domain.isNotBlank() && instanceUuid.isNotBlank()) {
            "Jio returned XML, but the required SIP username, password or IMS domain is missing."
        }
        return SipCredentials(line.host, line.number, username, password, domain, realm.ifBlank { domain }, instanceUuid, validity)
    }

    private fun credentialsQuery(permanent: Boolean, register: Boolean, encode: Boolean): String {
        val pairs = arrayListOf(
            "terminal_sw_version" to "RCSAndrd", "terminal_vendor" to hostname,
            "terminal_model" to hostname, "SMS_port" to "0", "act_type" to "volatile",
            "IMSI" to "", "msisdn" to "", "IMEI" to "", "vers" to "0", "token" to "",
            "rcs_state" to "0", "rcs_version" to "5.1B", "rcs_profile" to "joyn_blackbird",
            "client_vendor" to "JUIC", "default_sms_app" to "2", "default_vvm_app" to "0",
            "device_type" to "vvm", "client_version" to "JSEAndrd-1.0", "mac_address" to deviceMac(hostname),
            "alias" to hostname, "nwk_intf" to if (permanent) "wifi" else "eth"
        )
        if (register) pairs += "op_type" to "add"
        return pairs.joinToString(separator = if (encode) "&" else "&", postfix = if (register && !encode) "&" else "") {
            "${it.first}=${if (encode) enc(it.second) else it.second}"
        }
    }

    private fun deviceMac(name: String): String {
        val hash = name.toByteArray(StandardCharsets.UTF_8).fold(0L) { h, b -> (h * 33L + (b.toInt() and 0xff)) and 0xffff_ffffL }
        return "00:00:%02x:%02x:%02x:%02x".format(hash.toInt() and 0xff, (hash.toInt() ushr 8) and 0xff, (hash.toInt() ushr 16) and 0xff, (hash.toInt() ushr 24) and 0xff)
    }

    private fun request(scheme: String, host: String, port: Int, path: String, headers: Map<String, String>?): Triple<Int, String, Map<String, String>> {
        requireKnownLocalRouter(host)
        val url = java.net.URL("$scheme://$host:$port$path")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 4500; readTimeout = 12000; requestMethod = "GET"
            setRequestProperty("Connection", "close")
            headers?.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        if (conn is HttpsURLConnection) {
            val trust = object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            }
            val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trust), SecureRandom()) }
            conn.sslSocketFactory = ssl.socketFactory
            conn.hostnameVerifier = HostnameVerifier { _, _ -> isPrivateHost(host) }
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val responseHeaders = conn.headerFields.mapNotNull { (k, v) -> k?.let { it.lowercase() to v?.lastOrNull().orEmpty() } }.toMap()
            return Triple(code, body, responseHeaders)
        } finally { conn.disconnect() }
    }

    private fun requireWifi() {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm.activeNetwork ?: error("Connect to your JioAirFiber Wi-Fi first.")
        require(cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) { "Connect to your JioAirFiber Wi-Fi first." }
    }
    private fun gatewayIp(): String? {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val n = cm.activeNetwork ?: return null
        val lp: LinkProperties = cm.getLinkProperties(n) ?: return null
        return lp.routes.firstOrNull { it.isDefaultRoute }?.gateway?.takeIf { it is Inet4Address }?.hostAddress
    }
    private fun requireKnownLocalRouter(host: String) {
        requireWifi()
        require(isPrivateHost(host)) { "Provisioning is allowed only against a private local-network router." }
    }
    private fun isPrivateHost(host: String): Boolean = try {
        InetAddress.getAllByName(host).any { it.isSiteLocalAddress || it.isLoopbackAddress }
    } catch (_: Exception) { false }
    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
}
