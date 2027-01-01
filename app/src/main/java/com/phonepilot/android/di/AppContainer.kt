package com.phonepilot.android.di

import android.content.Context
import androidx.room.Room
import com.phonepilot.android.access.AutomationClient
import com.phonepilot.android.access.ShellUiAutomation
import com.phonepilot.android.agent.AgentEngine
import com.phonepilot.android.agent.AgentRuntime
import com.phonepilot.android.agent.AgentServices
import com.phonepilot.android.agent.SafetyPolicy
import com.phonepilot.android.attachments.AttachmentStore
import com.phonepilot.android.data.AppDatabase
import com.phonepilot.android.data.AppSettings
import com.phonepilot.android.data.CapabilityPolicies
import com.phonepilot.android.data.RunLogRepository
import com.phonepilot.android.data.SettingsRepository
import com.phonepilot.android.files.FileManager
import com.phonepilot.android.files.LocalFileAccess
import com.phonepilot.android.llm.OpenAiLlmClient
import com.phonepilot.android.mcp.McpToolLoader
import com.phonepilot.android.shell.RootShellBackend
import com.phonepilot.android.shell.RootManager
import com.phonepilot.android.shell.ShellGateway
import com.phonepilot.android.shell.ShizukuShellBackend
import com.phonepilot.android.shell.LinuxToolbox
import com.phonepilot.android.schedule.ScheduleManager
import com.phonepilot.android.system.AppController
import com.phonepilot.android.system.DeviceController
import com.phonepilot.android.system.DeviceDiagnostics
import com.phonepilot.android.system.LsposedController
import com.phonepilot.android.tools.AppControlTool
import com.phonepilot.android.tools.AndroidImageTool
import com.phonepilot.android.tools.AskUserTool
import com.phonepilot.android.tools.DeviceControlTool
import com.phonepilot.android.tools.FileCopyTool
import com.phonepilot.android.tools.FileArchiveTool
import com.phonepilot.android.tools.FileInspectTool
import com.phonepilot.android.tools.FileDeleteTool
import com.phonepilot.android.tools.FileDocxTool
import com.phonepilot.android.tools.FileListTool
import com.phonepilot.android.tools.FileMkdirTool
import com.phonepilot.android.tools.FileMoveTool
import com.phonepilot.android.tools.FileReadTool
import com.phonepilot.android.tools.FileStatTool
import com.phonepilot.android.tools.FileWriteTool
import com.phonepilot.android.tools.FinishTool
import com.phonepilot.android.tools.GetDeviceStatusTool
import com.phonepilot.android.tools.GetEnvironmentInfoTool
import com.phonepilot.android.tools.GetHardwareInfoTool
import com.phonepilot.android.tools.LaunchAppTool
import com.phonepilot.android.tools.ListAppsTool
import com.phonepilot.android.tools.LspBridgeTool
import com.phonepilot.android.tools.LspHookTool
import com.phonepilot.android.tools.LsposedControlTool
import com.phonepilot.android.tools.MediaFfmpegTool
import com.phonepilot.android.tools.ObserveScreenTool
import com.phonepilot.android.tools.OpenSettingsTool
import com.phonepilot.android.tools.OpenUriTool
import com.phonepilot.android.tools.RequestTakeoverTool
import com.phonepilot.android.tools.ShellExecTool
import com.phonepilot.android.tools.SubmitPlanTool
import com.phonepilot.android.tools.SystemUserControlTool
import com.phonepilot.android.tools.ToolRegistry
import com.phonepilot.android.tools.Tool
import com.phonepilot.android.tools.isToolVisible
import com.phonepilot.android.tools.UiGlobalActionTool
import com.phonepilot.android.tools.UiLongPressTool
import com.phonepilot.android.tools.UiScrollTool
import com.phonepilot.android.tools.UiSetTextTool
import com.phonepilot.android.tools.UiSwipeTool
import com.phonepilot.android.tools.UiTapTool
import com.phonepilot.android.tools.UpdateTaskBoardTool
import com.phonepilot.android.tools.WebDownloadTool
import com.phonepilot.android.tools.WebSearchTool
import com.phonepilot.android.tools.WaitForTool
import okhttp3.OkHttpClient
import java.io.File

class AppContainer(context: Context) {

    private val appAssets = context.assets
    val settingsRepository = SettingsRepository(context)
    val attachmentStore = AttachmentStore(context)
    val appController = AppController(context)
    val deviceController = DeviceController(context)

    private val shizukuShell = ShizukuShellBackend()
    private val rootShell = RootShellBackend()
    val linuxToolbox = LinuxToolbox(context)
    val shellGateway = ShellGateway(shizukuShell, rootShell, linuxToolbox)
    val localFileAccess = LocalFileAccess(context)
    val fileManager = FileManager(shellGateway, localFileAccess)
    private val ffmpegWorkRoot = File(context.cacheDir, "ffmpeg")
    private val imageToolDir = File(context.filesDir, "image-tools")
    private val imageWorkRoot = File(context.cacheDir, "images")
    private val docxWorkRoot = File(context.cacheDir, "docx")
    private val webWorkRoot = File(context.cacheDir, "web")

    // UI automation falls back to Root/Shizuku (uiautomator dump + input) when accessibility is off.
    val shellUiAutomation = ShellUiAutomation(context, shellGateway)
    val automation = AutomationClient(shellGateway, shellUiAutomation)

    val deviceDiagnostics = DeviceDiagnostics(context)
    val scheduleManager = ScheduleManager(context)
    val lsposedController = LsposedController(context)
    val services = AgentServices(automation, appController, deviceController, shellGateway, fileManager, deviceDiagnostics, lsposedController)
    val runtime = AgentRuntime()

    private val database = Room.databaseBuilder(context, AppDatabase::class.java, "phonepilot.db")
        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
        .build()
    val runLogRepository = RunLogRepository(database.runDao(), database.sessionDao())

    private val http: OkHttpClient = OpenAiLlmClient.httpClient(60)
    val mcpToolLoader = McpToolLoader(OpenAiLlmClient.httpClient(10))

    /** All built-in tools in stable declaration order; used by both the agent and tool management UI. */
    fun builtinTools(): List<Tool> = listOf(
        ObserveScreenTool(),
        GetDeviceStatusTool(),
        GetHardwareInfoTool(),
        GetEnvironmentInfoTool(),
        UpdateTaskBoardTool(),
        SubmitPlanTool(),
        AskUserTool(),
        WaitForTool(),
        UiTapTool(),
        UiLongPressTool(),
        UiScrollTool(),
        UiSetTextTool(),
        UiSwipeTool(),
        UiGlobalActionTool(),
        DeviceControlTool(),
        AppControlTool(),
        SystemUserControlTool(),
        LsposedControlTool(),
        LspBridgeTool(),
        LspHookTool(),
        ListAppsTool(),
        LaunchAppTool(),
        OpenSettingsTool(),
        OpenUriTool(),
        FileListTool(),
        FileStatTool(),
        FileReadTool(),
        FileWriteTool(),
        FileMkdirTool(),
        FileMoveTool(),
        FileCopyTool(),
        FileDeleteTool(),
        FileInspectTool(),
        FileArchiveTool(),
        FileDocxTool(docxWorkRoot),
        WebSearchTool(http),
        WebDownloadTool(http, webWorkRoot),
        MediaFfmpegTool(ffmpegWorkRoot),
        AndroidImageTool(appAssets, imageToolDir, imageWorkRoot),
        ShellExecTool(),
        FinishTool(),
        RequestTakeoverTool()
    )

    fun registry(extraTools: List<Tool> = emptyList(), settings: AppSettings? = null): ToolRegistry {
        val all = builtinTools() + extraTools
        if (settings == null) return ToolRegistry(all)
        val rootFeatures = settings.showRootFeatures || RootManager.granted.value
        val shellAvailable = shellGateway.available()
        return ToolRegistry(
            all.filter { it.name !in settings.disabledTools && isToolVisible(it.name, rootFeatures, shellAvailable) }
        )
    }

    fun createEngine(settings: AppSettings, extraTools: List<Tool> = emptyList()): AgentEngine = AgentEngine(
        llm = OpenAiLlmClient(http, settings),
        registry = registry(extraTools, settings),
        services = services,
        policy = SafetyPolicy(CapabilityPolicies.effective(settings)),
        settings = settings,
        runtime = runtime,
        settingsProvider = { settingsRepository.current() },
        onPlanApproved = { settingsRepository.update(planMode = false) },
        builtinCatalog = builtinTools(),
        registryProvider = { registry(extraTools, settingsRepository.current()) }
    )
}
