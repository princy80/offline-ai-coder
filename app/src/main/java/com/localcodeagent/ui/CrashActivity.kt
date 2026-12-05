package com.localcodeagent.ui

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView

class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val trace = intent.getStringExtra("trace") ?: "No stacktrace available"
        val tv = TextView(this).apply {
            text = "LocalCodeAgent Error (screenshot & share):\n\n$trace"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.BLACK)
            setPadding(32, 64, 32, 32)
            textSize = 12f
        }
        setContentView(ScrollView(this).apply { addView(tv) })
    }
}
