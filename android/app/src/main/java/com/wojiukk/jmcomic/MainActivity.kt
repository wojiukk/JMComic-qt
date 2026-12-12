package com.wojiukk.jmcomic

import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(16))
            setBackgroundColor(Color.WHITE)
        }

        val title = TextView(this).apply {
            text = "JMComic Android"
            textSize = 26f
            setTextColor(Color.rgb(35, 35, 35))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        root.addView(title, matchWrap())

        val subtitle = TextView(this).apply {
            text = "精简阅读器 · 个人使用"
            textSize = 14f
            gravity = Gravity.CENTER_HORIZONTAL
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(8), 0, dp(20))
        }
        root.addView(subtitle, matchWrap())

        val loginButton = Button(this).apply {
            text = "登录"
            setOnClickListener {
                Toast.makeText(context, "登录接口待接入", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(loginButton, matchWrap())

        val searchInput = EditText(this).apply {
            hint = "输入漫画名称或编号"
            setSingleLine(true)
        }
        root.addView(searchInput, matchWrap())

        val searchButton = Button(this).apply {
            text = "搜索"
            setOnClickListener {
                val keyword = searchInput.text.toString().trim()
                val message = if (keyword.isEmpty()) "请输入搜索内容" else "搜索接口待接入：$keyword"
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(searchButton, matchWrap())

        val readerButton = Button(this).apply {
            text = "打开阅读器"
            setOnClickListener {
                Toast.makeText(context, "阅读器页面待接入", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(readerButton, matchWrap())

        val status = TextView(this).apply {
            text = "当前版本 0.1.0 · 暂无广告组件"
            textSize = 12f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(24), 0, 0)
        }
        root.addView(status, matchWrap())

        setContentView(root)
    }

    private fun matchWrap(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(10)
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
