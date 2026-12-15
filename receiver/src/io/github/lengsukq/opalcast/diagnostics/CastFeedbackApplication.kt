package io.github.lengsukq.opalcast.diagnostics

import android.app.Application

/** A cold system job must be able to load the inbox without starting the cast UI. */
class CastFeedbackApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ReceiverFeedback.init(this)
    }
}
