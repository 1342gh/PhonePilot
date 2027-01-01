package com.phonepilot.android.access

data class NodeInfo(
    val ref: String,
    val className: String?,
    val text: String?,
    val contentDescription: String?,
    val viewId: String?,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val isClickable: Boolean,
    val isLongClickable: Boolean,
    val isEditable: Boolean,
    val isScrollable: Boolean,
    val isChecked: Boolean,
    val isEnabled: Boolean,
    val isFocused: Boolean,
    val isPassword: Boolean,
    val inputType: Int
) {
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val label: String? get() = text ?: contentDescription ?: viewId
}

data class ScreenSnapshot(
    val packageName: String,
    val activityName: String?,
    val title: String?,
    val isLocked: Boolean,
    val timestamp: Long,
    val generation: Long,
    val nodes: List<NodeInfo>,
    val screenshotBase64: String? = null
) {
    fun toPromptText(limitNodes: Int = 120, maxChars: Int = 12000): String {
        val sb = StringBuilder()
        sb.append("当前应用包名=").append(packageName).append('\n')
        sb.append("界面=").append(activityName ?: "未知").append('\n')
        sb.append("锁屏=").append(isLocked).append('\n')
        for (n in nodes.take(limitNodes)) {
            val label = n.label
            val flags = buildString {
                if (n.isClickable) append("可点 ")
                if (n.isEditable) append("可输入 ")
                if (n.isScrollable) append("可滚动 ")
                if (n.isPassword) append("密码字段 ")
            }
            sb.append('[').append(n.ref).append("] ")
                .append(n.className?.substringAfterLast('.') ?: "?")
                .append(' ').append(label ?: "")
                .append(' ').append(flags)
                .append("@(").append(n.left).append(',').append(n.top).append(")-(")
                .append(n.right).append(',').append(n.bottom).append(")\n")
            if (sb.length > maxChars) {
                sb.append("…（节点已截断）")
                break
            }
        }
        return sb.toString()
    }
}
