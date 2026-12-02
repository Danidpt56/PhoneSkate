package com.phoneskate.app

import android.app.Activity
import android.os.Bundle
import android.os.Process
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import java.io.PrintWriter
import java.io.StringWriter

class MainActivity : Activity() {
    private var view: SkateView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val crashPrefs = getSharedPreferences("crash", MODE_PRIVATE)

        // If the last run crashed, show the error on screen instead of failing silently.
        val old = crashPrefs.getString("log", null)
        if (old != null) {
            crashPrefs.edit().remove("log").apply()
            showError(old)
            return
        }
        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            crashPrefs.edit().putString("log", trace(e)).commit()
            Process.killProcess(Process.myPid())
        }
        try {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val v = SkateView(this)
            view = v
            setContentView(v)
        } catch (e: Throwable) {
            showError(trace(e))
        }
    }

    private fun trace(e: Throwable): String {
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        return sw.toString().take(3000)
    }

    private fun showError(msg: String) {
        val tv = TextView(this)
        tv.text = "ERROR (haz una captura y mandasela a Claude)\n\n$msg"
        tv.textSize = 12f
        tv.setPadding(24, 48, 24, 24)
        tv.setTextIsSelectable(true)
        val sv = ScrollView(this)
        sv.addView(tv)
        setContentView(sv)
    }

    override fun onResume() { super.onResume(); view?.start() }
    override fun onPause() { super.onPause(); view?.stop() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (view?.onBack() != true) super.onBackPressed()
    }
}
