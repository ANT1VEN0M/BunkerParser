package com.bunker.parser

import android.app.Application
import com.bunker.parser.core.DiagnosticLog

class BunkerParserApp : Application() {
    companion object {
        lateinit var instance: BunkerParserApp
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        DiagnosticLog.initialize(this)
        DiagnosticLog.event("Application created; native engine initialization is deferred until engine selection.")
    }
}
