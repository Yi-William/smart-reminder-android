package com.example.smartreminder

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class Reminder(val id: String, val title: String, val completed: Boolean = false)

// The activity and service access this store on the same main thread.
internal class ReminderStore(context: Context) {
    private val prefs = context.getSharedPreferences("reminder", Context.MODE_PRIVATE)

    var dormWifi: String?
        get() = prefs.getString("dorm_wifi", null)
        set(value) = prefs.edit { putString("dorm_wifi", value) }

    fun reminders(): List<Reminder> {
        val items = JSONArray(prefs.getString("tasks", "[]"))
        return List(items.length()) { index ->
            val item = items.getJSONObject(index)
            Reminder(item.getString("id"), item.getString("title"), item.getBoolean("completed"))
        }
    }

    fun add(title: String) {
        save(listOf(Reminder(UUID.randomUUID().toString(), title)) + reminders())
    }

    fun complete(id: String) {
        save(reminders().map { if (it.id == id) it.copy(completed = true) else it })
    }

    private fun save(reminders: List<Reminder>) {
        val items = JSONArray()
        reminders.forEach { reminder ->
            items.put(JSONObject().put("id", reminder.id).put("title", reminder.title)
                .put("completed", reminder.completed))
        }
        prefs.edit { putString("tasks", items.toString()) }
    }
}
