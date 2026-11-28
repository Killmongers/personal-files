package com.swastik.files

import android.app.Application
import com.swastik.files.security.KeystoreCipher
import com.swastik.files.security.VaultRepository

class PersonalFilesApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Ensure no decrypted preview temp files linger across app restarts or crashes.
        runCatching {
            val cipher = KeystoreCipher(this)
            VaultRepository(this, cipher).clearPreviewCache()
        }
    }
}
