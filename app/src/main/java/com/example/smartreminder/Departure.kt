package com.example.smartreminder

internal enum class DormWifiConnection { CONNECTED, DISCONNECTED, UNKNOWN }

internal class Departure {
    private var armed = false
    private var disconnectedAt: Long? = null

    fun update(connection: DormWifiConnection, time: Long) {
        when (connection) {
            DormWifiConnection.CONNECTED -> {
                armed = true
                disconnectedAt = null
            }
            DormWifiConnection.DISCONNECTED ->
                if (armed && disconnectedAt == null) disconnectedAt = time
            DormWifiConnection.UNKNOWN -> disconnectedAt = null
        }
    }

    fun remaining(time: Long): Long? =
        disconnectedAt?.let { (30_000L - (time - it)).coerceAtLeast(0) }

    fun confirm(time: Long): Boolean {
        if (remaining(time) != 0L) return false
        armed = false
        disconnectedAt = null
        return true
    }
}
