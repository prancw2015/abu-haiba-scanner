package com.abuhaiba.scanner

import android.app.Application
import com.abuhaiba.scanner.data.ScannerRepository
import com.abuhaiba.scanner.engine.DriveSyncManager
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics

class ScannerApp : Application() {
    lateinit var repository: ScannerRepository
        private set
    lateinit var driveSync: DriveSyncManager
        private set

    override fun onCreate() {
        super.onCreate()
        if (FirebaseOptions.fromResource(this) != null) {
            if (FirebaseApp.getApps(this).isEmpty()) {
                FirebaseApp.initializeApp(this)
            }
            FirebaseAnalytics.getInstance(this)
            FirebaseCrashlytics.getInstance().isCrashlyticsCollectionEnabled = true
        }
        repository = ScannerRepository(this)
        driveSync = DriveSyncManager(this, repository)
    }
}
