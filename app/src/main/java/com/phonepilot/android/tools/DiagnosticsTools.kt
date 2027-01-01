package com.phonepilot.android.tools

import kotlinx.serialization.json.JsonObject

class GetHardwareInfoTool : Tool {
    override val name = "get_hardware_info"
    override val description = "硬件级只读检测：SoC/CPU 型号与频率、GPU、内存、/data 存储、电池健康/温度/电压/电流/电量计、屏幕分辨率与刷新率、温控状态、传感器类型、摄像头、WiFi/蓝牙/NFC/GPS/生物识别等硬件特性。用户要做硬件检测、配置评估、电池/性能/屏幕/传感器查询时优先用它；不要只用 get_device_status 或逐条 shell。"
    override val parameters = obj()

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "只读硬件检测")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val report = ctx.services.deviceDiagnostics.hardwareReport(ctx.services.shellGateway)
        return ToolResult(true, report)
    }
}

class GetEnvironmentInfoTool : Tool {
    override val name = "get_environment_info"
    override val description = "系统/运行环境只读检测：Android/Build/安全补丁、内核、ABI、语言时区、SELinux、Verified Boot、Root/Shizuku 后端与已知 Root 工具、开发者选项/ADB、网络传输与私有 DNS、无障碍服务、默认输入法、应用包数量、AI控制台 权限与自动化方式。做环境检测、安全/调试状态、Root/系统版本查询时优先用它。"
    override val parameters = obj()

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "只读环境检测")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val report = ctx.services.deviceDiagnostics.environmentReport(ctx.services.shellGateway, ctx.settings)
        return ToolResult(true, report)
    }
}

private fun obj() = Schemas.obj()
