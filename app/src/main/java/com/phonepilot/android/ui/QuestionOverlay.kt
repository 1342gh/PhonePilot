package com.phonepilot.android.ui

import android.content.Context
import android.content.Intent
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
import com.phonepilot.android.agent.UserAnswer
import com.phonepilot.android.agent.UserQuestion

/**
 * A system overlay question card shown while AI控制台 is operating another app. It can answer
 * with one of the model-provided options or skip; free-text answers open AI控制台 so the user
 * can type in the in-app PendingQuestionCard. It uses the same overlay permission pattern as
 * [ConfirmationOverlay].
 */
class QuestionOverlay(
    context: Context,
    private val onAnswer: (UserAnswer) -> Unit
) {
    private val appContext = context.applicationContext
    private val themed = ContextThemeWrapper(context, R.style.Theme_PhonePilot)
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var rootView: View? = null

    fun canShow(): Boolean = Settings.canDrawOverlays(appContext)

    fun show(question: UserQuestion) {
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

        card.addView(labelView("AI 想问你", 22f, true))
        val prompt = labelView(question.question, 16f).apply {
            setTextIsSelectable(true)
            setPadding(0, dp(10), 0, dp(10))
        }
        card.addView(ScrollView(themed).apply {
            addView(prompt)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(190)
            )
        })

        fun addButton(text: String, tint: Int?, action: () -> Unit) {
            val button = Button(themed).apply {
                this.text = text
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setOnClickListener {
                    hide()
                    action()
                }
                if (tint != null) {
                    backgroundTintList = ColorStateList.valueOf(tint)
                    setTextColor(Color.WHITE)
                }
            }
            card.addView(
                button,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
            )
        }

        if (question.options.isEmpty()) {
            val hint = labelView("这需要自由回答。请打开 AI控制台，在输入区域上方填写回答。", 14f)
            hint.setPadding(0, dp(6), 0, dp(6))
            card.addView(hint)
        } else {
            question.options.forEach { option ->
                addButton(option, Color.parseColor("#1A73E8")) {
                    onAnswer(UserAnswer(text = option))
                }
            }
        }
        if (question.allowFreeText) {
            addButton("打开 AI控制台 自定义回答", null) { openApp() }
        }
        addButton("跳过这个问题", Color.parseColor("#6B7280")) {
            onAnswer(UserAnswer(skipped = true))
        }

        root.addView(card)
        rootView = root
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.CENTER }
        try {
            windowManager.addView(root, params)
        } catch (e: Exception) {
            rootView = null
        }
    }

    private fun openApp() {
        val intent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        runCatching { appContext.startActivity(intent) }
    }

    fun hide() {
        val view = rootView ?: return
        rootView = null
        runCatching { windowManager.removeView(view) }
    }
}
