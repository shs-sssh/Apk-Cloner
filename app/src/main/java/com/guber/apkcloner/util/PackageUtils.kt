package com.guber.apkcloner.util

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import java.io.File

object PackageUtils {

	data class AppInfo(
		val packageName: String,
		val label: String,
		val icon: Drawable,
		val sourceDir: String,
		val isSystemApp: Boolean,
		val isClone: Boolean,
		val updateAvailable: Boolean = false
	)

	fun getInstalledApps(context: Context, includeSystem: Boolean = false): List<AppInfo> {
		val pm = context.packageManager
		val keystoreDir = File(context.filesDir, "keystores")

		// Some ROMs fail while PackageManager transfers the full installed-app list
		// over Binder. Fall back to launcher activities, which returns a smaller list.
		val applications = try {
			pm.getInstalledApplications(PackageManager.GET_META_DATA)
		} catch (_: RuntimeException) {
			queryLauncherApplications(pm)
		}

		return applications.asSequence()
			.filter { includeSystem || (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
			.distinctBy { it.packageName }
			.mapNotNull { appInfo ->
				try {
					AppInfo(
						packageName = appInfo.packageName,
						label = pm.getApplicationLabel(appInfo).toString(),
						icon = pm.getApplicationIcon(appInfo),
						sourceDir = appInfo.sourceDir,
						isSystemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
						isClone = File(keystoreDir, "${appInfo.packageName}.jks").exists()
					)
				} catch (_: RuntimeException) {
					// An app can be removed while the list is being rendered.
					null
				}
			}
			.sortedBy { it.label.lowercase() }
			.toList()
	}

	private fun queryLauncherApplications(pm: PackageManager): List<ApplicationInfo> {
		return try {
			val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
			pm.queryIntentActivities(launcherIntent, 0)
				.mapNotNull { it.activityInfo?.applicationInfo }
				.distinctBy { it.packageName }
		} catch (_: RuntimeException) {
			emptyList()
		}
	}

	fun getAppLabel(context: Context, packageName: String): String {
		val pm = context.packageManager
		val appInfo = pm.getApplicationInfo(packageName, 0)
		return pm.getApplicationLabel(appInfo).toString()
	}
}
