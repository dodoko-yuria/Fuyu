package dev.sakura.app

import android.app.backup.BackupAgentHelper
import android.app.backup.FullBackupDataOutput

/** Prepare legacy metadata before Android can upload any file. No credentials are exported. */
class SakuraBackupAgent : BackupAgentHelper() {
    override fun onFullBackup(data: FullBackupDataOutput) {
        dev.sakura.app.data.ImageHeaderVault.prepareSystemBackup(this)
        super.onFullBackup(data)
    }
}
