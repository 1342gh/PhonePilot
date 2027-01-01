package com.phonepilot.android.ui

import com.phonepilot.android.agent.AgentStatus
import com.phonepilot.android.data.PermissionMode

fun statusLabel(status: AgentStatus): String = when (status) {
    AgentStatus.IDLE -> "空闲"
    AgentStatus.RUNNING -> "运行中"
    AgentStatus.WAITING_CONFIRMATION -> "等待确认"
    AgentStatus.WAITING_USER -> "等待回答"
    AgentStatus.WAITING_PLAN -> "等待计划审查"
    AgentStatus.SUCCEEDED -> "完成（模型报告，请核对结果）"
    AgentStatus.FAILED -> "失败"
    AgentStatus.CANCELLED -> "已取消"
    AgentStatus.TAKE_OVER -> "用户接管"
}

fun permissionLabel(mode: PermissionMode): String = when (mode) {
    PermissionMode.READ_ONLY -> "只读"
    PermissionMode.CONFIRM -> "确认"
    PermissionMode.FULL -> "完全"
    PermissionMode.CUSTOM -> "自定义"
}
