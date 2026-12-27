package com.abuhaiba.scanner

import android.app.Application
import com.abuhaiba.scanner.data.ScannerRepository
import com.abuhaiba.scanner.engine.DriveSyncManager

class ScannerApp : Application() {
    lateinit var repository: ScannerRepository
        private set
    lateinit var driveSync: DriveSyncManager
        private set

    override fun onCreate() {
        super.onCreate()
        repository = ScannerRepository(this)
        driveSync = DriveSyncManager(this, repository)
    }
}
