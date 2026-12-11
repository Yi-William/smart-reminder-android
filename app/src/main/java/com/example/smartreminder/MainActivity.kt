package com.example.smartreminder

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.smartreminder.ui.theme.SmartReminderTheme

private enum class SetupIssue(val description: String, val settings: String? = null) {
    LOCATION_OFF("请开启系统定位以识别 Wi-Fi 名称。", Settings.ACTION_LOCATION_SOURCE_SETTINGS),
    LOCATION_PERMISSION("请允许应用使用精确位置以识别 Wi-Fi 名称。", Settings.ACTION_APPLICATION_DETAILS_SETTINGS),
    NOTIFICATIONS("请在系统设置中允许监听状态及待办通知。", Settings.ACTION_APP_NOTIFICATION_SETTINGS),
    NO_WIFI("请先连上宿舍 Wi-Fi。"),
    START_FAILED("暂时无法开始监听，请在此页面重试。")
}

class MainActivity : ComponentActivity() {
    private val store by lazy { ReminderStore(this) }
    private var reminders by mutableStateOf(emptyList<Reminder>())
    private var dormWifi by mutableStateOf<String?>(null)
    private var selectedId by mutableStateOf<String?>(null)
    private var setupIssue by mutableStateOf<SetupIssue?>(null)
    private var bindingWifi = false

    private val locationRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        when {
            !hasPreciseLocation() -> setupIssue = SetupIssue.LOCATION_PERMISSION
            !locationEnabled() -> setupIssue = SetupIssue.LOCATION_OFF
            bindingWifi -> saveCurrentWifi()
            else -> enableMonitoring()
        }
    }

    private val notificationsRequest = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        if (notificationsEnabled()) beginService()
        else setupIssue = SetupIssue.NOTIFICATIONS
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        bindingWifi = savedInstanceState?.getBoolean("bindingWifi") == true
        selectedId = if (savedInstanceState == null) intent.getStringExtra(REMINDER_ID)
            else savedInstanceState.getString(REMINDER_ID)
        refresh()
        enableEdgeToEdge()
        setContent { SmartReminderTheme { ReminderScreen() } }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        if (DormWifiService.state.isActive()) {
            val issue = when {
                !locationEnabled() -> SetupIssue.LOCATION_OFF
                !hasPreciseLocation() -> SetupIssue.LOCATION_PERMISSION
                !notificationsEnabled() -> SetupIssue.NOTIFICATIONS
                else -> null
            }
            if (issue != null) {
                pauseMonitoring()
                setupIssue = issue
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        selectedId = intent.getStringExtra(REMINDER_ID)
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(REMINDER_ID, selectedId)
        outState.putBoolean("bindingWifi", bindingWifi)
        super.onSaveInstanceState(outState)
    }

    @Composable
    private fun ReminderScreen() {
        val selected = reminders.firstOrNull { it.id == selectedId }
        BackHandler(enabled = selected != null) { selectedId = null }

        Scaffold { insets ->
            Column(
                modifier = Modifier.fillMaxSize().padding(insets).imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (selected == null) {
                    ReminderList()
                } else {
                    Column(
                        Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        TextButton(onClick = { selectedId = null }) { Text("返回待办") }
                        Text(selected.title, style = MaterialTheme.typography.headlineMedium)
                        if (selected.completed) {
                            Text("已完成")
                        } else {
                            Button(onClick = {
                                complete(selected.id)
                                selectedId = null
                            }) { Text("标记完成") }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ReminderList() {
        var draft by rememberSaveable { mutableStateOf("") }
        val focus = LocalFocusManager.current
        val pending = reminders.filterNot(Reminder::completed)
        val completed = reminders.filter(Reminder::completed)

        fun add() {
            val title = draft.trim()
            if (title.isEmpty()) return
            store.add(title)
            draft = ""
            focus.clearFocus()
            refresh()
        }

        LazyColumn(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("出门提醒", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.headlineLarge)
            }
            item { WifiPanel() }
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("新待办") },
                        placeholder = { Text("例如 打印资料") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { add() })
                    )
                    Button(enabled = draft.isNotBlank(), onClick = { add() }) { Text("添加") }
                }
            }
            item {
                Text("待办", style = MaterialTheme.typography.titleLarge)
                if (pending.isEmpty()) {
                    Text("还没有待办", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(pending, key = Reminder::id) { reminder ->
                Column {
                    Row(
                        Modifier.fillMaxWidth().clickable { selectedId = reminder.id },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = false, onCheckedChange = { complete(reminder.id) })
                        Text(reminder.title, Modifier.padding(end = 12.dp))
                    }
                    HorizontalDivider()
                }
            }
            if (completed.isNotEmpty()) {
                item { Text("已完成", style = MaterialTheme.typography.titleLarge) }
                items(completed, key = Reminder::id) {
                    Text(it.title, Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    @Composable
    private fun WifiPanel() {
        val state = DormWifiService.state
        val status = when (state) {
            MonitorState.OFF -> "监听已暂停"
            MonitorState.WAITING -> "等待连上宿舍 Wi-Fi"
            MonitorState.CONNECTED -> "已连上宿舍 Wi-Fi"
            MonitorState.CONFIRMING -> "Wi-Fi 已断开，正在确认"
            MonitorState.DEPARTED -> "本次出门已确认"
            MonitorState.ERROR -> "监听已停止，请检查定位和通知权限后重试"
        }
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(dormWifi ?: "宿舍 Wi-Fi 未设置", style = MaterialTheme.typography.titleMedium)
                Text(if (dormWifi == null) "连上宿舍 Wi-Fi 后，把当前网络设为出门提醒的依据。" else status)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (dormWifi != null) {
                        FilledTonalButton(onClick = {
                            if (state.isActive()) pauseMonitoring() else prepareMonitoring(bind = false)
                        }) { Text(if (state.isActive()) "暂停监听" else "开启监听") }
                    }
                    TextButton(onClick = { prepareMonitoring(bind = true) }) {
                        Text(if (dormWifi == null) "设为宿舍 Wi-Fi" else "重新设置")
                    }
                }
                setupIssue?.let { issue ->
                    Text(issue.description, color = MaterialTheme.colorScheme.error)
                    issue.settings?.let { action ->
                        TextButton(onClick = { openSettings(action) }) { Text("打开系统设置") }
                    }
                }
            }
        }
    }

    private fun prepareMonitoring(bind: Boolean) {
        setupIssue = null
        bindingWifi = bind
        when {
            !locationEnabled() -> setupIssue = SetupIssue.LOCATION_OFF
            !hasPreciseLocation() -> locationRequest.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
            bind -> saveCurrentWifi()
            else -> enableMonitoring()
        }
    }

    private fun saveCurrentWifi() {
        val name = currentWifiName()
        if (name == null) {
            setupIssue = SetupIssue.NO_WIFI
            return
        }
        store.dormWifi = name
        refresh()
        enableMonitoring()
    }

    private fun enableMonitoring() {
        when {
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED ->
                notificationsRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
            !notificationsEnabled() -> setupIssue = SetupIssue.NOTIFICATIONS
            else -> beginService()
        }
    }

    private fun beginService() {
        try {
            startForegroundService(Intent(this, DormWifiService::class.java))
        } catch (_: IllegalStateException) {
            setupIssue = SetupIssue.START_FAILED
        } catch (_: SecurityException) {
            setupIssue = SetupIssue.LOCATION_PERMISSION
        }
    }

    private fun pauseMonitoring() {
        setupIssue = null
        stopService(Intent(this, DormWifiService::class.java))
    }

    private fun openSettings(action: String) {
        val intent = Intent(action)
        when (action) {
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS ->
                intent.data = Uri.fromParts("package", packageName, null)
            Settings.ACTION_APP_NOTIFICATION_SETTINGS ->
                intent.putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        }
        startActivity(intent)
    }

    private fun complete(id: String) {
        store.complete(id)
        cancelReminderNotification(id)
        refresh()
    }

    private fun refresh() {
        dormWifi = store.dormWifi
        reminders = store.reminders()
    }
}

private fun MonitorState.isActive() = this != MonitorState.OFF && this != MonitorState.ERROR
