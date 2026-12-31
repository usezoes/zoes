package app.zoes.android

import android.app.Application
import android.os.Build
import app.zoes.stores.AppModel
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class ZoesApplication : Application() {
    /** Lives as long as the process, so a rotation or a closed activity keeps the machines' links. */
    val model: AppModel by lazy {
        AppModel(
            vault = KeystoreVault(File(noBackupFilesDir, "machines.bin")),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            phoneName = Build.MODEL,
            drafts = SavedDrafts(this),
        ).also { it.start() }
    }
}
