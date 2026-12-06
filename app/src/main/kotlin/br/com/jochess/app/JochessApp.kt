package br.com.jochess.app

import android.app.Application
import br.com.jochess.app.data.AppContainer
import br.com.jochess.app.data.BackupWorker

class JochessApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        BackupWorker.schedule(this)
    }
}
