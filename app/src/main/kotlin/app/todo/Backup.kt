package app.todo

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.os.Build
import android.os.ParcelFileDescriptor

/** Android's own backup of all files, unless it is turned off in the settings. Moving to a new phone by cable or Wi-Fi always works. */
class Backup : BackupAgent() {
    override fun onFullBackup(data: FullBackupDataOutput) {
        val toNewPhone = Build.VERSION.SDK_INT >= 28 && data.transportFlags and FLAG_DEVICE_TO_DEVICE_TRANSFER != 0
        if (toNewPhone || cloudBackup(this)) super.onFullBackup(data)
    }

    // Only for backups of single values, which the manifest rules out.
    override fun onBackup(old: ParcelFileDescriptor?, data: BackupDataOutput?, new: ParcelFileDescriptor?) = Unit
    override fun onRestore(data: BackupDataInput?, version: Int, new: ParcelFileDescriptor?) = Unit
}
