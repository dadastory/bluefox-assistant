package ai.bluefox

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.security.MessageDigest

internal fun launchLabel(request: String): String? {
    val text = request.trim().trimEnd('。','.','!','！').trim()
    val label = Regex("^(?:(?:请|请帮我|帮我)?(?:打开|启动)\\s*|(?:please\\s+)?(?:open|launch)\\s+)(.+)$", RegexOption.IGNORE_CASE)
        .matchEntire(text)?.groupValues?.get(1)?.trim() ?: return null
    return label.takeIf { it.length in 1..80 && it.none { c -> c.isISOControl() || c.category == CharCategory.FORMAT } }
}

// A launcher entry is not an authorization to use deep links or act inside an app.
data class LaunchTarget(val pkg: String, val activity: String, val label: String, val install: String) {
    val grant get() = "$install/$activity:$label"
    fun intent() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(ComponentName(pkg,activity)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

@Suppress("DEPRECATION")
internal fun Context.launchTarget(name: String): LaunchTarget? {
    val pm = packageManager
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val match = pm.queryIntentActivities(home,0).filter {
        it.activityInfo.exported && it.activityInfo.packageName != packageName &&
            it.loadLabel(pm).toString().equals(name,ignoreCase=true)
    }.singleOrNull() ?: return null
    val pkg = match.activityInfo.packageName
    val info = pm.getPackageInfo(pkg,PackageManager.GET_SIGNING_CERTIFICATES)
    val signatures = info.signingInfo?.apkContentsSigners?.takeIf { it.isNotEmpty() } ?: return null
    val hashes = signatures.map { signer ->
        MessageDigest.getInstance("SHA-256").digest(signer.toByteArray()).joinToString("") { "%02x".format(it) }
    }.sorted().joinToString("+")
    return LaunchTarget(pkg,match.activityInfo.name,match.loadLabel(pm).toString(),"${info.firstInstallTime}/$hashes")
}
