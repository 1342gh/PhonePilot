package com.phonepilot.android.xposed

/** Shared constants for the opt-in command channel exposed by the AI控制台 LSPosed module. */
object LspBridgeProtocol {
    const val ACTION = "com.phonepilot.android.action.LSP_BRIDGE"
    const val PERMISSION = "com.phonepilot.android.permission.LSP_BRIDGE"
    const val EXTRA_COMMAND = "command"
    const val EXTRA_NAMESPACE = "namespace"
    const val EXTRA_KEY = "key"
    const val EXTRA_VALUE = "value"
    const val EXTRA_PACKAGE = "package"
    const val EXTRA_CLASS_NAME = "class_name"
    const val EXTRA_METHOD_NAME = "method_name"
    const val EXTRA_RULE = "rule"
    const val EXTRA_RULE_ID = "rule_id"
    const val PROTOCOL_VERSION = 1
}
