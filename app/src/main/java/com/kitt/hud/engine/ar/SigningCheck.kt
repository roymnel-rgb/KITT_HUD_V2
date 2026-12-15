package com.kitt.hud.engine.ar

import android.content.Context
import android.content.pm.PackageManager
import java.security.MessageDigest

/**
 * Compares the SHA-1 of the certificate this APK is signed with against the fingerprint registered
 * in Google Cloud for ARCore keyless authorization. The fingerprint is public, not a secret.
 */
object SigningCheck {
    const val REGISTERED_SHA1 = "DE:F0:EC:54:86:3E:59:37:36:70:8B:E7:17:8C:BD:98:94:49:6F:FB"

    fun normalize(fp: String): String =
        fp.filter { it.isLetterOrDigit() }.uppercase()

    fun matches(a: String?, b: String?): Boolean =
        a != null && b != null && normalize(a).isNotEmpty() && normalize(a) == normalize(b)

    fun hex(bytes: ByteArray): String =
        bytes.joinToString(":") { "%02X".format(it.toInt() and 0xFF) }

    fun sha1Of(cert: ByteArray): String = hex(MessageDigest.getInstance("SHA-1").digest(cert))

    /** SHA-1 of the installed APK's signer, or null if it cannot be read. */
    @Suppress("DEPRECATION")
    fun installedSha1(context: Context): String? = runCatching {
        val pm = context.packageManager
        val bytes = if (android.os.Build.VERSION.SDK_INT >= 28) {
            val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val signers = info.signingInfo
            val sigs = if (signers?.hasMultipleSigners() == true) signers.apkContentsSigners else signers?.signingCertificateHistory
            sigs?.firstOrNull()?.toByteArray()
        } else {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()?.toByteArray()
        }
        bytes?.let { sha1Of(it) }
    }.getOrNull()
}
