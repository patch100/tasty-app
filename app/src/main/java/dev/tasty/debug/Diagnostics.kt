package dev.tasty.debug

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings as AndroidSettings
import androidx.core.content.ContextCompat
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import dev.tasty.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Builds a plain-text debug report for sharing: device + radio state, permissions, events, own logcat. */
object Diagnostics {
    private const val GMS = "com.google.android.gms"

    private data class LastError(val what: String, val error: Throwable?, val at: Long)

    @Volatile private var lastError: LastError? = null

    fun recordError(what: String, error: Throwable?) {
        lastError = LastError(what, error, System.currentTimeMillis())
    }

    /** "8 (INTERNAL_ERROR): <message>" for Play services errors, otherwise the exception type + message. */
    fun describeError(error: Throwable): String = when (error) {
        is ApiException -> buildString {
            append(error.statusCode).append(" (").append(ConnectionsStatusCodes.getStatusCodeString(error.statusCode)).append(")")
            error.status.statusMessage?.takeIf { it.isNotBlank() }?.let { append(": ").append(it) }
            if (error.status.hasResolution()) append(" [has resolution]")
        }
        else -> "${error.javaClass.simpleName}: ${error.message}"
    }

    data class Radios(
        val bluetooth: Boolean?, val wifi: Boolean?, val location: Boolean?,
        val airplane: Boolean?, val vpn: Boolean?, val powerSave: Boolean?,
    )

    fun radios(context: Context): Radios = Radios(
        bluetooth = runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled }.getOrNull(),
        wifi = runCatching { context.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled }.getOrNull(),
        location = runCatching {
            val lm = context.getSystemService(LocationManager::class.java)
            if (Build.VERSION.SDK_INT >= 28) lm?.isLocationEnabled else lm?.isProviderEnabled(LocationManager.GPS_PROVIDER)
        }.getOrNull(),
        airplane = runCatching { AndroidSettings.Global.getInt(context.contentResolver, AndroidSettings.Global.AIRPLANE_MODE_ON, 0) == 1 }.getOrNull(),
        vpn = runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            cm?.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }.getOrNull(),
        powerSave = runCatching { context.getSystemService(PowerManager::class.java)?.isPowerSaveMode }.getOrNull(),
    )

    /** A short, user-facing nudge when a radio Nearby relies on is off, or null if nothing obvious. */
    fun nearbyHint(context: Context): String? {
        val r = radios(context)
        val off = buildList {
            if (r.airplane == true) add("Airplane mode is on")
            if (r.bluetooth == false) add("Bluetooth is off")
            if (r.wifi == false) add("Wi-Fi is off")
            if (r.location == false && Build.VERSION.SDK_INT <= 32) add("Location is off")
        }
        return off.takeIf { it.isNotEmpty() }?.joinToString(", ", postfix = ".")
    }

    suspend fun report(context: Context): String = withContext(Dispatchers.IO) {
        val app = context.container
        val pm = context.packageManager
        val me = runCatching { pm.getPackageInfo(context.packageName, 0) }.getOrNull()
        val gms = runCatching { pm.getPackageInfo(GMS, 0) }.getOrNull()
        val debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)
        val nano = runCatching { app.describer.nano.status().name }.getOrElse { "error: ${it.message}" }
        val r = radios(context)
        fun onOff(v: Boolean?) = when (v) { true -> "on"; false -> "off"; null -> "unknown" }

        buildString {
            appendLine("Tasty debug report — ${stamp.format(Date())}")
            appendLine()
            appendLine("== App")
            appendLine("version: ${me?.versionName} (${me?.longVersionCodeCompat()}) ${if (debuggable) "debug" else "release"}")
            appendLine("display name: \"${app.settings.displayName.value}\" (${app.settings.displayName.value.length} chars)")
            appendLine("session phase: ${app.session.state.value.phase}")
            appendLine("Gemini Nano: $nano · cloud key: ${if (app.settings.geminiApiKey.value.isBlank()) "not set" else "set"} · model: ${app.settings.geminiModel.value}")
            appendLine()
            appendLine("== Device")
            appendLine("${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}, patch ${Build.VERSION.SECURITY_PATCH}")
            appendLine("Play services: ${gms?.versionName ?: "not found"} (${gms?.longVersionCodeCompat()})")
            appendLine()
            appendLine("== Radios")
            appendLine("bluetooth ${onOff(r.bluetooth)} · wifi ${onOff(r.wifi)} · location ${onOff(r.location)} · airplane ${onOff(r.airplane)} · vpn ${onOff(r.vpn)} · battery saver ${onOff(r.powerSave)}")
            appendLine()
            appendLine("== Permissions")
            nearbyPermissionNames().forEach { p ->
                val granted = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
                appendLine("${p.substringAfterLast('.')}: ${if (granted) "granted" else "DENIED"}")
            }
            appendLine()
            appendLine("== Last error")
            appendLine(lastError?.let { "${stamp.format(Date(it.at))} ${it.what}: ${it.error?.let(::describeError) ?: "-"}" } ?: "none")
            lastError?.error?.let { appendLine(it.stackTraceToString().lines().take(25).joinToString("\n")) }
            appendLine()
            appendLine("== Events")
            DebugLog.snapshot().ifEmpty { listOf("(none)") }.forEach(::appendLine)
            appendLine()
            appendLine("== Logcat (this app only)")
            append(ownLogcat())
        }
    }

    fun share(context: Context, report: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Tasty debug report")
            putExtra(Intent.EXTRA_TEXT, report)
        }
        context.startActivity(Intent.createChooser(send, "Share debug report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun copy(context: Context, report: String) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Tasty debug report", report))
    }

    private fun nearbyPermissionNames(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= 31) addAll(listOf(Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN))
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        if (Build.VERSION.SDK_INT >= 37) add(Manifest.permission.ACCESS_LOCAL_NETWORK)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    /** Apps may read only their own process's log lines, which is all we ask for. */
    private fun ownLogcat(): String = runCatching {
        val proc = ProcessBuilder("logcat", "-d", "-t", "400", "--pid=${Process.myPid()}").redirectErrorStream(true).start()
        proc.inputStream.bufferedReader().use { it.readText() }.also { proc.waitFor() }
    }.getOrElse { "couldn't read logcat: ${it.message}" }

    @Suppress("DEPRECATION")
    private fun android.content.pm.PackageInfo.longVersionCodeCompat(): Long =
        if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
}
