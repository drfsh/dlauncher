package com.therafsh.dlauncher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import java.io.File

/**
 * Puts a new version of dLauncher in, from a file the user has chosen. When a file manager does that Android takes it for
 * a download: it restricts the app's settings and switches the gesture service off. A session of an app that does not say
 * where its file is from is not treated like that, so the service stays on.
 */
object Updater {
    /** Not to be trusted with anything but a newer dLauncher; what is wrong with the file is said in words. */
    private class Unfit(message: String) : Exception(message)

    /** Copies the file, looks at it and hands it to Android, which asks the user. Not on the main thread. Returns what went wrong. */
    fun install(c: Context, uri: Uri): String? {
        val file = File(c.cacheDir, "update.apk")
        return try {
            (c.contentResolver.openInputStream(uri) ?: throw Unfit("Couldn't read that file")).use { from -> file.outputStream().use { from.copyTo(it) } }
            check(c, file)
            commit(c, file)
            null
        } catch (e: Unfit) {
            e.message
        } catch (e: Exception) {
            Edge.log("no update: $e")
            "Couldn't read that file"
        } finally {
            file.delete()
        }
    }

    private fun check(c: Context, file: File) {
        val pm = c.packageManager
        val new: PackageInfo = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: throw Unfit("That is not an app file")
        if (new.packageName != c.packageName) throw Unfit("That is not dLauncher")
        val signers = new.signingInfo?.apkContentsSigners.orEmpty()
        if (signers.isNotEmpty() && signers.none { pm.hasSigningCertificate(c.packageName, it.toByteArray(), PackageManager.CERT_INPUT_RAW_X509) })
            throw Unfit("That file is signed with another key")
        if (new.longVersionCode < pm.getPackageInfo(c.packageName, 0).longVersionCode) throw Unfit("That version is older than this one")
    }

    private fun commit(c: Context, file: File) {
        val installer = c.packageManager.packageInstaller
        // what an earlier try has left behind
        installer.mySessions.forEach { try { installer.abandonSession(it.sessionId) } catch (e: Exception) { Edge.log("old session: $e") } }
        // no setPackageSource: that is what would cost the gesture service
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(c.packageName)
            setSize(file.length())
        })
        try {
            installer.openSession(id).use { s ->
                s.openWrite("dlauncher", 0, file.length()).use { to ->
                    file.inputStream().use { it.copyTo(to) }
                    s.fsync(to)
                }
                // Android adds its answer to the intent
                s.commit(PendingIntent.getBroadcast(c, id, Intent(c, UpdateReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
            }
        } catch (e: Exception) {
            installer.abandonSession(id)
            throw e
        }
    }
}

/** What Android says about the update. After a success this is already the new version. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Edge.log("update: $status ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        val words = when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                try {
                    c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return
                } catch (e: Exception) {
                    "Android didn't ask about the update"
                }
            }
            PackageInstaller.STATUS_SUCCESS -> "dLauncher ${c.packageManager.getPackageInfo(c.packageName, 0).versionName} is installed"
            PackageInstaller.STATUS_FAILURE_ABORTED -> return
            PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough storage for the update"
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "That file doesn't fit this phone or this dLauncher"
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "The phone blocked the update"
            else -> "The update was not installed"
        }
        Toast.makeText(c, words, Toast.LENGTH_LONG).show()
    }
}
