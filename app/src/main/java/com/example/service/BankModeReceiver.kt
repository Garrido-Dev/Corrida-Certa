package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.example.R

/**
 * Receiver interno acionado pela notificação persistente ("Modo Banco") para desligar
 * rapidamente a Acessibilidade e o card flutuante antes de abrir aplicativos bancários.
 */
class BankModeReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_PAUSE_FOR_BANK = "com.example.action.PAUSE_FOR_BANK_MODE"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_PAUSE_FOR_BANK) return
        val pausedDirect = RideAccessibilityService.pauseForBankMode(context)
        if (pausedDirect) {
            Toast.makeText(context, R.string.msg_bank_mode_paused, Toast.LENGTH_LONG).show()
        } else {
            runCatching {
                context.startActivity(AccessibilityStatusHelper.createAccessibilitySettingsIntent())
            }
            Toast.makeText(context, R.string.msg_bank_mode_open_settings, Toast.LENGTH_LONG).show()
        }
    }
}
