package com.senvia.workspace.ui

import android.app.Activity
import android.app.AlertDialog
import android.os.Looper
import com.senvia.workspace.log.SenviaCrashRecorder

/**
 * Lifecycle-Guarded UI & Dialog Execution Gate for SenviaOS.
 *
 * Prevents `WindowManager$BadTokenException`, `IllegalStateException`, and detached-Activity
 * property crashes when background threads complete after the user has navigated away or
 * closed a screen, logging any unexpected callback exception into `SenviaCrashRecorder`.
 */
object SenviaSafeUi {

    fun isActivityAlive(activity: Activity?): Boolean =
        activity != null && !activity.isFinishing && !activity.isDestroyed

    fun canShowDialog(activity: Activity?): Boolean {
        if (!isActivityAlive(activity)) return false
        val decor = activity?.window?.decorView ?: return false
        return decor.windowToken != null || decor.isAttachedToWindow
    }

    fun runOnUiIfAlive(activity: Activity?, where: String = "", block: () -> Unit) {
        val act = activity ?: return
        if (!isActivityAlive(act)) return
        val label = where.ifBlank { act.javaClass.simpleName }

        val safeTask = Runnable {
            if (!isActivityAlive(act)) return@Runnable
            try {
                block()
            } catch (t: Throwable) {
                SenviaCrashRecorder.recordGuardedUiFault(act, label, t)
            }
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            safeTask.run()
        } else {
            act.runOnUiThread(safeTask)
        }
    }

    fun showDialogSafely(
        activity: Activity?,
        configure: (AlertDialog.Builder) -> Unit,
    ): AlertDialog? {
        val act = activity ?: return null
        if (!canShowDialog(act)) return null
        return try {
            val builder = AlertDialog.Builder(act)
            configure(builder)
            if (!canShowDialog(act)) return null
            val dlg = builder.create()
            dlg.show()
            dlg
        } catch (t: Throwable) {
            SenviaCrashRecorder.recordGuardedUiFault(act, "${act.javaClass.simpleName}#showDialogSafely", t)
            null
        }
    }
}
