package com.liteaudio.app

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val content = TextView(this).apply {
            textSize = 16f
            setPadding(0, 48, 0, 0)
            text = "History: abhi koi track nahi chala."
        }

        val historyTab = TextView(this).apply {
            text = "History"
            textSize = 18f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 24, 0, 24)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val libraryTab = TextView(this).apply {
            text = "Library"
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 24)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        historyTab.setOnClickListener {
            historyTab.setTypeface(null, Typeface.BOLD)
            libraryTab.setTypeface(null, Typeface.NORMAL)
            content.text = "History: abhi koi track nahi chala."
        }

        libraryTab.setOnClickListener {
            libraryTab.setTypeface(null, Typeface.BOLD)
            historyTab.setTypeface(null, Typeface.NORMAL)
            content.text = "Library: Playlists, Likes, aur Import yahan aayenge."
        }

        tabs.addView(historyTab)
        tabs.addView(libraryTab)
        root.addView(tabs)
        root.addView(content)

        setContentView(root)
    }
}
