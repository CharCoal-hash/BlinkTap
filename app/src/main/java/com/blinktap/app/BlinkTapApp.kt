package com.blinktap.app

import android.app.Application
import android.content.Intent
import com.blinktap.app.ui.CrashActivity
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.system.exitProcess

class BlinkTapApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val stackTrace = sw.toString()

                // Persist last crash as backup in case launching CrashActivity fails
                getSharedPreferences("blinktap_crash", MODE_PRIVATE)
                    .edit()
                    .putString("last_crash", stackTrace)
                    .commit()

                val intent = Intent(this, CrashActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    putExtra(CrashActivity.EXTRA_STACK_TRACE, stackTrace)
                }
                startActivity(intent)
                android.os.Process.killProcess(android.os.Process.myPid())
                exitProcess(10)
            }.onFailure {
                defaultHandler?.uncaughtException(thread, throwable)
            }
        }
    }
}
