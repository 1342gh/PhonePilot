package com.phonepilot.fixture

import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class FixtureActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        val title = TextView(this).apply {
            text = "PhonePilot Fixture"
            textSize = 22f
        }
        val calc = Button(this).apply { text = "计算 12×7" }
        val result = TextView(this).apply { text = "结果：" }
        val input = EditText(this).apply { hint = "输入内容" }
        val password = EditText(this).apply {
            hint = "密码"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val readBtn = Button(this).apply { text = "读取输入" }
        val clearBtn = Button(this).apply { text = "清空结果" }

        calc.setOnClickListener { result.text = "结果：84" }
        readBtn.setOnClickListener { result.text = "读取到：${input.text}" }
        clearBtn.setOnClickListener { result.text = "结果：" }

        column.addView(title)
        column.addView(calc)
        column.addView(result)
        column.addView(input)
        column.addView(password)
        column.addView(readBtn)
        column.addView(clearBtn)
        for (i in 1..30) {
            column.addView(TextView(this).apply { text = "条目 $i" })
        }

        val scroll = ScrollView(this)
        scroll.addView(column)
        setContentView(scroll)
    }
}
