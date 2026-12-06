package com.beradeep.aiyo.ui

import android.app.Application
import android.util.Log
import com.posthog.android.PostHogAndroid
import com.posthog.android.PostHogAndroidConfig

class AiyoUiApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        val token = BuildConfig.POSTHOG_PROJECT_TOKEN?.trim()
        if (token.isNullOrBlank()) {
            reportMissingConfiguration("POSTHOG_PROJECT_TOKEN")
            return
        }

        val host = BuildConfig.POSTHOG_HOST?.trim()
        if (host.isNullOrBlank()) {
            reportMissingConfiguration("POSTHOG_HOST")
            return
        }

        PostHogAndroid.setup(
            this,
            PostHogAndroidConfig(
                projectToken = token,
                host = host,
            ).apply {
                debug = BuildConfig.DEBUG
                errorTrackingConfig.autoCapture = true
                logs.serviceName = "aiyo-ui"
                logs.environment = if (BuildConfig.DEBUG) "debug" else "release"
            }
        )
    }

    private fun reportMissingConfiguration(variableName: String) {
        if (BuildConfig.DEBUG) {
            Log.e(
                "PostHog",
                "$variableName variable required by PostHog is missing or un-configured, this causes events to be silently missed. This error stops appearing once $variableName is configured"
            )
        }
    }
}
