package sgl.android.ads

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.util.JsonReader
import android.util.JsonToken
import android.webkit.WebSettings
import java.io.InputStream
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import org.json.JSONObject
import sgl.ads.ConsentProbe

/** The consent request of Google's User Messaging Platform, sent again on the side to see what a
 *  failed requestConsentInfoUpdate got (ConsentAds.probeConsentRequest). UMP turns every network or
 *  server problem into error 2 and keeps the detail to logcat.
 *
 *  Mirrors UMP 4.0.0 (com.google.android.gms.internal.consent_sdk.zzw): a POST of JSON to
 *  CONSENT_URL with the WebView user agent, 10 s to connect and 30 s to read; the answer starts
 *  with a guard line, then the JSON. Fields UMP takes from its own storage (consent_syncing_id,
 *  stored_infos_map) and the screen insets are left out. Nothing is stored or changed: UMP's state
 *  stays its own. Blocking: call off the UI thread. */
internal class ConsentProbeRequest(private val context: Context) {

    fun run(): ConsentProbe {
        val started = SystemClock.elapsedRealtime()
        var code = -1
        var error = ""
        var cause = ""
        var bodyStart = ""
        var parsed = false
        var signal = ""
        try {
            val connection = URL(CONSENT_URL).openConnection() as HttpURLConnection
            try {
                userAgent()?.let { connection.setRequestProperty("User-Agent", it) }
                connection.connectTimeout = 10000
                connection.readTimeout = 30000
                connection.doOutput = true
                connection.requestMethod = "POST"
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(requestBody().toByteArray(Charsets.UTF_8)) }
                code = connection.responseCode
                val header = connection.getHeaderField("x-ump-using-header")
                val body = read(if (code == 200) connection.inputStream else connection.errorStream)
                // The JSON is in the header when there is one, else after the body's guard line.
                val json = header ?: body.substringAfter('\n', "")
                bodyStart = oneLine(if (code == 200 && header == null) json else body)
                if (code == 200) {
                    signal = consentSignal(json) ?: ""
                    parsed = isJsonObject(json)
                }
            } finally {
                connection.disconnect()
            }
        } catch (e: Throwable) {
            error = describe(e)
            var root: Throwable = e
            while (root.cause != null && root.cause !== root) root = root.cause!!
            if (root !== e) cause = describe(root)
        }
        val latency = SystemClock.elapsedRealtime() - started

        var controlCode = -1
        var controlError = ""
        try {
            val connection = URL(CONTROL_URL).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10000
                connection.readTimeout = 10000
                connection.instanceFollowRedirects = false
                controlCode = connection.responseCode
            } finally {
                connection.disconnect()
            }
        } catch (e: Throwable) {
            controlError = describe(e)
        }

        val (network, vpn, privateDns) = networkState()
        return ConsentProbe(code, latency, error, cause, bodyStart, parsed, signal,
            controlCode, controlError, network, vpn, privateDns)
    }

    private fun requestBody(): String {
        val pm = context.packageManager
        val packageName = context.packageName
        val appId = try {
            pm.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
                .metaData?.getString("com.google.android.gms.ads.APPLICATION_ID") ?: ""
        } catch (e: Exception) { "" }
        val label = try { pm.getApplicationLabel(context.applicationInfo).toString() } catch (e: Exception) { "" }
        val version = try { pm.getPackageInfo(packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
        val metrics = context.resources.displayMetrics
        return JSONObject()
            .put("admob_app_id", appId)
            .put("device_info", JSONObject()
                .put("os_type", "ANDROID")
                .put("model", Build.MODEL)
                .put("android_api_level", Build.VERSION.SDK_INT))
            .put("language_code", Locale.getDefault().toLanguageTag())
            .put("tag_for_under_age_of_consent", false)
            .put("screen_info", JSONObject()
                .put("width", metrics.widthPixels)
                .put("height", metrics.heightPixels)
                .put("density", metrics.density.toDouble()))
            .put("app_info", JSONObject()
                .put("package_name", packageName)
                .put("publisher_display_name", label)
                .put("version", version))
            .put("sdk_info", JSONObject().put("version", UMP_SDK_VERSION))
            .toString()
    }

    private fun userAgent(): String? = try {
        WebSettings.getDefaultUserAgent(context)
    } catch (e: Throwable) {
        System.getProperty("http.agent")
    }

    private fun read(stream: InputStream?): String {
        if (stream == null) return ""
        return stream.use { input ->
            val bytes = ByteArray(MAX_BODY_BYTES)
            var total = 0
            while (total < bytes.size) {
                val n = input.read(bytes, total, bytes.size - total)
                if (n < 0) break
                total += n
            }
            String(bytes, 0, total, Charsets.UTF_8)
        }
    }

    /** The top-level consent_signal, read without building the whole (large) answer. */
    private fun consentSignal(json: String): String? = try {
        JsonReader(StringReader(json)).use { reader ->
            reader.beginObject()
            var found: String? = null
            while (found == null && reader.hasNext()) {
                if (reader.nextName() == "consent_signal" && reader.peek() == JsonToken.STRING) found = reader.nextString()
                else reader.skipValue()
            }
            found
        }
    } catch (e: Exception) { null }

    /** The answer is one complete JSON object, as UMP parses it. A body cut at MAX_BODY_BYTES fails. */
    private fun isJsonObject(json: String): Boolean = try {
        JsonReader(StringReader(json)).use { reader ->
            reader.skipValue()
            reader.peek() == JsonToken.END_DOCUMENT
        }
    } catch (e: Exception) { false }

    private fun networkState(): Triple<String, Boolean, String> = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = cm.activeNetwork
        val caps = active?.let { cm.getNetworkCapabilities(it) }
        val network = when {
            active == null || caps == null -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
        val vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ?: false
        val privateDns = if (Build.VERSION.SDK_INT >= 28 && active != null) {
            val link = cm.getLinkProperties(active)
            when {
                link == null -> ""
                !link.isPrivateDnsActive -> "off"
                else -> link.privateDnsServerName ?: "auto"
            }
        } else ""
        Triple(network, vpn, privateDns)
    } catch (e: Throwable) {
        Triple("", false, "")
    }

    private fun describe(e: Throwable): String = oneLine("${e.javaClass.simpleName.ifEmpty { e.javaClass.name }}: ${e.message ?: ""}")

    private fun oneLine(text: String): String =
        text.replace(Regex("\\s+"), " ").trim().take(MAX_TEXT)

    companion object {
        const val CONSENT_URL = "https://fundingchoicesmessages.google.com/a/consent"
        /** Google's connectivity check: an empty 204 from another Google server. */
        const val CONTROL_URL = "https://www.google.com/generate_204"
        /** The user-messaging-platform dependency (gradle/libs.versions.toml). */
        const val UMP_SDK_VERSION = "4.0.0"
        private const val MAX_BODY_BYTES = 512 * 1024
        private const val MAX_TEXT = 300
    }
}
