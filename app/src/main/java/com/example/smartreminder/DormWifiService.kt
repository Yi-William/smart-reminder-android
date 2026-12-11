package com.example.smartreminder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.SupplicantState
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class MonitorState { OFF, WAITING, CONNECTED, CONFIRMING, DEPARTED, ERROR }

internal const val REMINDER_ID = "com.example.smartreminder.REMINDER_ID"
private const val STATUS_CHANNEL = "dorm_wifi_status"
private const val REMINDER_CHANNEL = "departure_reminders"
private const val STATUS_ID = 1
private const val REMINDER_NOTIFICATION_ID = 2

internal fun Context.hasPreciseLocation(): Boolean =
    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

internal fun Context.locationEnabled(): Boolean =
    getSystemService(LocationManager::class.java).isLocationEnabled

internal fun Context.notificationsEnabled(): Boolean {
    val manager = getSystemService(NotificationManager::class.java)
    return manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(STATUS_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE &&
        manager.getNotificationChannel(REMINDER_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
}

private fun WifiInfo?.ssidOrNull(): String? = this?.ssid
    ?.takeUnless { it == WifiManager.UNKNOWN_SSID }
    ?.removeSurrounding("\"")
    ?.takeIf { it.isNotEmpty() }

@Suppress("DEPRECATION")
internal fun Context.currentWifiName(): String? =
    applicationContext.getSystemService(WifiManager::class.java).connectedSsid()

@Suppress("DEPRECATION")
private fun WifiManager.connectedSsid(): String? =
    connectionInfo?.takeIf { it.supplicantState == SupplicantState.COMPLETED }.ssidOrNull()

internal fun Context.cancelReminderNotification(id: String) {
    getSystemService(NotificationManager::class.java).cancel(id, REMINDER_NOTIFICATION_ID)
}

class DormWifiService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private val wifi by lazy { applicationContext.getSystemService(WifiManager::class.java) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val store by lazy { ReminderStore(this) }
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:departure")
            .apply { setReferenceCounted(false) }
    }
    private val wifiNetworks = mutableMapOf<Network, String?>()
    private var departure = Departure()
    private var configuredWifi: String? = null
    private var registered = false
    private var wifiReceiverRegistered = false
    private var lastConnection: DormWifiConnection? = null

    private val confirmation = Runnable { updateConnection() }
    private val wifiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            updateConnection()
        }
    }
    private val callback = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
        override fun onAvailable(network: Network) {
            wifiNetworks[network] = null
            updateConnection()
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            wifiNetworks[network] = (capabilities.transportInfo as? WifiInfo).ssidOrNull()
            updateConnection()
        }

        override fun onLost(network: Network) {
            wifiNetworks.remove(network)
            updateConnection()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ssid = store.dormWifi
        if (ssid == null || !requirementsMet()) {
            fail()
            return START_NOT_STICKY
        }
        if (configuredWifi != ssid) {
            configuredWifi = ssid
            departure = Departure()
            lastConnection = null
            state = MonitorState.WAITING
        }
        if (registered) {
            updateConnection()
            return START_NOT_STICKY
        }

        try {
            createChannels()
            startForeground(STATUS_ID, statusNotification())
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            connectivity.registerNetworkCallback(request, callback, handler)
            registered = true
            val filter = IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION).apply {
                addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            }
            registerReceiver(wifiReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            wifiReceiverRegistered = true
            updateConnection()
        } catch (exception: RuntimeException) {
            Log.w("DormWifiService", "Could not start monitoring", exception)
            fail()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(confirmation)
        if (registered) {
            registered = false
            connectivity.unregisterNetworkCallback(callback)
        }
        if (wifiReceiverRegistered) unregisterReceiver(wifiReceiver)
        if (wakeLock.isHeld) wakeLock.release()
        if (state != MonitorState.ERROR) state = MonitorState.OFF
        super.onDestroy()
    }

    private fun requirementsMet() =
        hasPreciseLocation() && locationEnabled() && notificationsEnabled()

    private fun fail() {
        state = MonitorState.ERROR
        stopSelf()
    }

    private fun updateConnection() {
        if (!registered) return
        if (!requirementsMet()) {
            fail()
            return
        }

        val ssid = configuredWifi ?: return
        val connection = when {
            !wifi.isWifiEnabled -> DormWifiConnection.DISCONNECTED
            ssid in wifiNetworks.values || ssid == wifi.connectedSsid() -> DormWifiConnection.CONNECTED
            wifiNetworks.values.any { it == null } -> DormWifiConnection.UNKNOWN
            else -> DormWifiConnection.DISCONNECTED
        }
        if (connection != lastConnection) {
            Log.d("DormWifiService", "Wi-Fi connection state: $connection")
            lastConnection = connection
        }
        val now = SystemClock.elapsedRealtime()
        departure.update(connection, now)
        val confirmed = departure.confirm(now)
        val remaining = departure.remaining(now)
        handler.removeCallbacks(confirmation)
        when {
            confirmed -> {
                state = MonitorState.DEPARTED
                notifyUnfinishedReminders()
            }
            connection == DormWifiConnection.CONNECTED -> state = MonitorState.CONNECTED
            remaining != null -> state = MonitorState.CONFIRMING
            state != MonitorState.DEPARTED || connection == DormWifiConnection.UNKNOWN ->
                state = MonitorState.WAITING
        }
        if (remaining != null) {
            // Keep the short debounce running when the screen is off.
            if (!wakeLock.isHeld) wakeLock.acquire(remaining + 5_000L)
            handler.postDelayed(confirmation, remaining)
        } else if (wakeLock.isHeld) {
            wakeLock.release()
        }
    }

    private fun createChannels() {
        notifications.createNotificationChannels(
            listOf(
                NotificationChannel(STATUS_CHANNEL, "Wi-Fi 监听状态", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(REMINDER_CHANNEL, "出门待办", NotificationManager.IMPORTANCE_DEFAULT)
            )
        )
    }

    private fun statusNotification(): Notification =
        Notification.Builder(this, STATUS_CHANNEL)
            .setSmallIcon(R.drawable.ic_reminder)
            .setContentTitle("正在监听宿舍 Wi-Fi")
            .setContentText("点此查看状态或暂停")
            .setContentIntent(openApp())
            .setOngoing(true)
            .setShowWhen(false)
            .build()

    private fun notifyUnfinishedReminders() {
        store.reminders().filterNot(Reminder::completed).forEach { reminder ->
            val notification = Notification.Builder(this, REMINDER_CHANNEL)
                .setSmallIcon(R.drawable.ic_reminder)
                .setContentTitle(reminder.title)
                .setContentText("出门待办")
                .setStyle(Notification.BigTextStyle().bigText(reminder.title))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(openApp(reminder.id))
                .build()
            notifications.notify(reminder.id, REMINDER_NOTIFICATION_ID, notification)
        }
    }

    private fun openApp(reminderId: String? = null): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .setAction(if (reminderId == null) "show_reminders" else "show_reminder:$reminderId")
        reminderId?.let { intent.putExtra(REMINDER_ID, it) }
        return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        internal var state by mutableStateOf(MonitorState.OFF)
            private set
    }
}
