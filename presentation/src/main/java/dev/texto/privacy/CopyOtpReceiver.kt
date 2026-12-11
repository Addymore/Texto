package dev.texto.privacy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import dev.octoshrimpy.quik.common.util.ClipboardUtils
import dev.octoshrimpy.quik.receiver.MessageMarkReceiver

/**
 * Handles one-tap "Copy <OTP>" action from incoming SMS notifications.
 * Copies the code offline and marks the thread as read so the notification dismisses cleanly.
 */
class CopyOtpReceiver : BroadcastReceiver() {

    companion object {
        const val EXTRA_OTP_CODE = "extra_otp_code"
        const val EXTRA_THREAD_ID = "extra_thread_id"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val code = intent.getStringExtra(EXTRA_OTP_CODE)?.takeIf { it.isNotBlank() } ?: return
        val threadId = intent.getLongExtra(EXTRA_THREAD_ID, 0L)

        ClipboardUtils.copy(context, code)
        Toast.makeText(context, "Copied code $code", Toast.LENGTH_SHORT).show()

        if (threadId > 0L) {
            val markReadIntent = Intent(context, MessageMarkReceiver::class.java)
                .putExtra("threadId", threadId)
                .putExtra("type", MessageMarkReceiver.MarkType.Read.ordinal)
            context.sendBroadcast(markReadIntent)
        }
    }
}
