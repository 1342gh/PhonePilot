package com.phonepilot.android.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.phonepilot.android.R
import com.phonepilot.android.agent.ConfirmationDecision
import com.phonepilot.android.agent.ConfirmationRequest

/**
 * A system overlay confirmation card. It is shown while PhonePilot is running in the background
 * (i.e. while the agent is operating another app), which the in-activity dialog cannot cover.
 */
class ConfirmationOverlay(
    context: Context,
    private val onDecision: (ConfirmationDecision) -> Unit
) {
    private val appContext = context.applicationContext
    private val themed = ContextThemeWrapper(context, R.style.Theme_PhonePilot)
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var rootView: View? = null

    fun canShow(): Boolean = Settings.canDrawOverlays(appContext)

    fun show(request: ConfirmationRequest) {
        hide()
        if (!canShow()) return

        val density = themed.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val root = FrameLayout(themed).apply {
            setBackgroundColor(Color.parseColor("#99000000"))
            isClickable = true
        }
        val card = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(20).toFloat()
            }
            elevation = dp(8).toFloat()
        }
        card.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ).apply {
            leftMargin = dp(18)
            rightMargin = dp(18)
        }

        fun labelView(text: String, sizeSp: Float, bold: Boolean = false): TextView =
            TextView(themed).apply {
                this.text = text
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
                setTextColor(Color.parseColor("#1C1B1F"))
                if (bold) setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(4), 0, dp(4))
            }

        card.addView(labelView("需要你确认操作", 22f, true))
        card.addView(labelView("工具：${request.tool}    风险：${request.risk}", 14f).apply {
            setTextColor(Color.parseColor("#B3261E"))
        })

        val detail = labelView(request.detail, 15f).apply {
            setTextIsSelectable(true)
            setPadding(0, dp(10), 0, dp(10))
        }
        val scroll = ScrollView(themed).apply {
            addView(detail)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(220)
            )
        }
        card.addView(scroll)

        fun makeButton(
            text: String,
            decision: ConfirmationDecision,
            tint: Int? = null
        ): Button = Button(themed).apply {
            this.text = text
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setOnClickListener {
                hide()
                onDecision(decision)
            }
            if (tint != null) {
                backgroundTintList = ColorStateList.valueOf(tint)
                setTextColor(Color.WHITE)
            }
        }

        fun addRow(vararg buttons: Button) {
            val row = LinearLayout(themed).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            buttons.forEachIndexed { index, button ->
                row.addView(
                    button,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        rightMargin = if (index == buttons.lastIndex) 0 else dp(8)
                    }
                )
            }
            card.addView(row)
        }

        addRow(
            makeButton("允许一次", ConfirmationDecision.APPROVE, Color.parseColor("#1B7F3B")),
            makeButton("本任务允许", ConfirmationDecision.APPROVE_FOR_TASK, Color.parseColor("#1B7F3B"))
        )
        addRow(
            makeButton("拒绝", ConfirmationDecision.DENY),
            makeButton("我来接管", ConfirmationDecision.TAKE_OVER, Color.parseColor("#1A73E8"))
        )
        addRow(makeButton("停止任务", ConfirmationDecision.STOP, Color.parseColor("#B3261E")))

        root.addView(card)
        rootView = root

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        try {
            windowManager.addView(root, params)
        } catch (e: Exception) {
            rootView = null
        }
    }

    fun hide() {
        val view = rootView ?: return
        rootView = null
        runCatching { windowManager.removeView(view) }
    }
}
