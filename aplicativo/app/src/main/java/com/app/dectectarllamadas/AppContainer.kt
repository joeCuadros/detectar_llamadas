package com.app.dectectarllamadas

import android.content.Context
import android.os.SystemClock
import com.app.dectectarllamadas.account.AccountRepository
import com.app.dectectarllamadas.account.CaregiverLock
import com.app.dectectarllamadas.alert.AlertConfig
import com.app.dectectarllamadas.alert.AlertSettingsRepository
import com.app.dectectarllamadas.alert.UrlConnectionTransport
import com.app.dectectarllamadas.alert.WapiClient
import com.app.dectectarllamadas.family.FamilyRepository
import com.app.dectectarllamadas.security.KeystoreSecureStore

/** Process-wide manual dependency graph. Everything is local to the phone. */
class AppContainer private constructor(context: Context) {
    private val store = KeystoreSecureStore(context)
    val account = AccountRepository(store)
    val family = FamilyRepository(store)
    val alertSettings = AlertSettingsRepository(store)
    val caregiverLock = CaregiverLock { SystemClock.elapsedRealtime() }
    val whatsapp = WapiClient(UrlConnectionTransport())

    /** Fresh snapshot for the alert dispatcher. */
    fun alertConfig(): AlertConfig = AlertConfig(
        token = alertSettings.token().orEmpty(),
        threshold = alertSettings.threshold(),
        recipients = family.alertRecipients().map { it.phoneDigits },
        protectedName = account.profile()?.protectedName ?: "la persona protegida",
    )

    companion object {
        @Volatile private var instance: AppContainer? = null
        fun get(context: Context): AppContainer = instance ?: synchronized(this) {
            instance ?: AppContainer(context.applicationContext).also { instance = it }
        }
    }
}
