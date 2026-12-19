package com.voiceagent.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log

object AppLauncherHelper {
    private const val TAG = "AppLauncherHelper"
    const val CHROME_PACKAGE = "com.android.chrome"
    const val YOUTUBE_PACKAGE = "com.google.android.youtube"
    const val AI_STUDIO_URL = "https://aistudio.google.com/prompts/new_chat"

    private val knownAppPackages = mapOf(
        "youtube" to YOUTUBE_PACKAGE,
        "you tube" to YOUTUBE_PACKAGE,
        "chrome" to CHROME_PACKAGE,
        "google chrome" to CHROME_PACKAGE,
        "browser" to CHROME_PACKAGE,
        "settings" to "com.android.settings",
        "setting" to "com.android.settings",
        "whatsapp" to "com.whatsapp",
        "instagram" to "com.instagram.android",
        "maps" to "com.google.android.apps.maps",
        "google maps" to "com.google.android.apps.maps",
        "gmail" to "com.google.android.gm",
        "play store" to "com.android.vending",
        "spotify" to "com.spotify.music",
        "telegram" to "org.telegram.messenger",
        "calculator" to "com.google.android.calculator",
        "clock" to "com.google.android.deskclock",
        "calendar" to "com.google.android.calendar",
        "camera" to "com.android.camera",
        "messages" to "com.google.android.apps.messaging",
        "phone" to "com.android.dialer"
    )

    fun launchApp(
        context: Context?,
        appQuery: String,
        packageNameHint: String? = null
    ): Boolean {
        if (context == null) return false
        val normalizedQuery = appQuery.trim().lowercase()

        if (normalizedQuery == "settings" || normalizedQuery == "setting" ||
            packageNameHint == "com.android.settings"
        ) {
            return launchSettings(context)
        }

        val resolvedPackage = resolvePackageName(context, normalizedQuery, packageNameHint)
        if (resolvedPackage != null) {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(resolvedPackage)?.apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                )
            }
            if (launchIntent != null) {
                return try {
                    context.startActivity(launchIntent)
                    true
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to launch resolved package=$resolvedPackage", e)
                    false
                }
            }
        }

        return false
    }

    fun launchUrlInChrome(context: Context?, url: String): Boolean {
        if (context == null) return false
        val uri = Uri.parse(url)
        val chromeIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(CHROME_PACKAGE)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }

        return try {
            context.startActivity(chromeIntent)
            true
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Chrome not found, attempting default browser", e)
            try {
                val fallback = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
                true
            } catch (ex: Exception) {
                Log.e(TAG, "Failed to open URL in any browser", ex)
                false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error launching Chrome for URL=$url", e)
            false
        }
    }

    private fun launchSettings(context: Context): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Unable to open Android Settings", e)
            false
        }
    }

    fun resolvePackageName(
        context: Context,
        normalizedQuery: String,
        packageNameHint: String?
    ): String? {
        if (!packageNameHint.isNullOrBlank() && isPackageInstalled(context, packageNameHint)) {
            return packageNameHint
        }

        knownAppPackages[normalizedQuery]?.let { knownPkg ->
            if (isPackageInstalled(context, knownPkg)) {
                return knownPkg
            }
        }

        if (normalizedQuery.contains(".")) {
            if (isPackageInstalled(context, normalizedQuery)) {
                return normalizedQuery
            }
        }

        return findInstalledAppByLabel(context, normalizedQuery)
    }

    private fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return try {
            context.packageManager.getLaunchIntentForPackage(packageName) != null
        } catch (_: Exception) {
            false
        }
    }

    private fun findInstalledAppByLabel(context: Context, query: String): String? {
        if (query.isBlank()) return null
        return try {
            val pm = context.packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val apps = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
            var partialMatch: String? = null

            for (resolveInfo in apps) {
                val label = resolveInfo.loadLabel(pm)?.toString()?.trim()?.lowercase().orEmpty()
                val pkg = resolveInfo.activityInfo?.packageName ?: continue
                if (label == query) {
                    return pkg
                }
                if (partialMatch == null && (label.contains(query) || query.contains(label))) {
                    if (label.length >= 3) {
                        partialMatch = pkg
                    }
                }
            }
            partialMatch
        } catch (e: Exception) {
            Log.w(TAG, "Error querying installed launcher apps", e)
            null
        }
    }
}
