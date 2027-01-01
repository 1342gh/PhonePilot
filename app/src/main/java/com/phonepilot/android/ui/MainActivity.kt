package com.phonepilot.android.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.phonepilot.android.ui.theme.PhonePilotTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: MainViewModel = viewModel()
            val editorVm: FileEditorViewModel = viewModel()
            val fmVm: FileManagerViewModel = viewModel()
            PhonePilotTheme {
                PhonePilotRoot(vm, editorVm, fmVm)
            }
        }
    }
}

@Composable
private fun PhonePilotRoot(vm: MainViewModel, editorVm: FileEditorViewModel, fmVm: FileManagerViewModel) {
    // Main tabs: chat / tasks / more; settings -> capabilities is a separate detail stack.
    var screen by rememberSaveable { mutableStateOf("chat") }
    var settingsReturn by rememberSaveable { mutableStateOf("chat") }
    var capabilitiesReturn by rememberSaveable { mutableStateOf("settings") }
    var logsReturn by rememberSaveable { mutableStateOf("chat") }
    val context = LocalContext.current

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.refreshCapabilities()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        vm.refreshCapabilities()
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = screen != "chat") {
        screen = when (screen) {
            "settings" -> settingsReturn
            "capabilities" -> capabilitiesReturn
            "logs" -> logsReturn
            "editor" -> "more"
            "browser" -> "more"
            "tools" -> "more"
            "filemanager" -> "more"
            else -> "chat"
        }
    }

    // Separate saveable-state groups per screen. Without these keys, Compose can reuse the
    // previous screen's rememberScrollState slot when navigating to CapabilityScreen, so it opens
    // already scrolled past its overview card.
    when (screen) {
        "settings" -> key("settings-screen") {
            SettingsScreen(
                vm = vm,
                onBack = { screen = settingsReturn },
                onOpenCapabilities = {
                    capabilitiesReturn = "settings"
                    screen = "capabilities"
                }
            )
        }
        "capabilities" -> key("capabilities-screen") {
            CapabilityScreen(vm = vm, onBack = { screen = capabilitiesReturn })
        }
        "logs" -> key("logs-screen") {
            LogScreen(onBack = { screen = logsReturn })
        }
        "editor" -> key("editor-screen") {
            FileEditorScreen(vm = editorVm, onBack = { screen = "more" })
        }
        "browser" -> key("browser-screen") {
            BrowserScreen(onBack = { screen = "more" })
        }
        "tools" -> key("tools-screen") {
            ToolManagementScreen(vm = vm, onBack = { screen = "more" })
        }
        "filemanager" -> key("filemanager-screen") {
            FileManagerScreen(
                vm = fmVm,
                onBack = { screen = "more" },
                onEditFile = { path ->
                    editorVm.openFile(path)
                    screen = "editor"
                }
            )
        }
        "tasks" -> key("tasks-screen") {
            TaskCenterScreen(
                vm = vm,
                onOpenChat = { screen = "chat" },
                onOpenMore = { screen = "more" },
                onOpenRun = { sessionId ->
                    if (vm.sessionBusy.value) {
                        Toast.makeText(context, "有任务正在运行或处理中，暂时不能切换会话", Toast.LENGTH_SHORT).show()
                    } else {
                        vm.selectSession(sessionId)
                        screen = "chat"
                    }
                }
            )
        }
        "more" -> key("more-screen") {
            MoreHubScreen(
                vm = vm,
                onOpenChat = { screen = "chat" },
                onOpenTasks = { screen = "tasks" },
                onOpenSettings = {
                    settingsReturn = "more"
                    screen = "settings"
                },
                onOpenCapabilities = {
                    capabilitiesReturn = "more"
                    screen = "capabilities"
                },
                onOpenLogs = {
                    logsReturn = "more"
                    screen = "logs"
                },
                onOpenEditor = { screen = "editor" },
                onOpenBrowser = { screen = "browser" },
                onOpenTools = { screen = "tools" },
                onOpenFileManager = { screen = "filemanager" }
            )
        }
        else -> key("chat-screen") {
            ChatScreen(
                vm = vm,
                onOpenSettings = {
                    settingsReturn = "chat"
                    screen = "settings"
                },
                onOpenLogs = {
                    logsReturn = "chat"
                    screen = "logs"
                },
                onOpenTasks = { screen = "tasks" },
                onOpenMore = { screen = "more" }
            )
        }
    }
}
