package org.nina.app

import android.app.Application
import org.nina.app.data.NinaRepository
import kotlinx.coroutines.*

class NinaApplication : Application() {
    val repository by lazy { NinaRepository(this) }
    override fun onCreate() {
        super.onCreate()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { repository.recoverInterruptedSessions() }
    }
}
