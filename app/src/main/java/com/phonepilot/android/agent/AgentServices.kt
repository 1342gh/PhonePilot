package com.phonepilot.android.agent

import com.phonepilot.android.access.AutomationClient
import com.phonepilot.android.files.FileManager
import com.phonepilot.android.shell.ShellGateway
import com.phonepilot.android.system.AppController
import com.phonepilot.android.system.DeviceController
import com.phonepilot.android.system.DeviceDiagnostics
import com.phonepilot.android.system.LsposedController

/** Cross-cutting services handed to every tool and the agent loop. */
class AgentServices(
    val automation: AutomationClient,
    val appController: AppController,
    val deviceController: DeviceController,
    val shellGateway: ShellGateway,
    val fileManager: FileManager,
    val deviceDiagnostics: DeviceDiagnostics,
    val lsposedController: LsposedController
)
