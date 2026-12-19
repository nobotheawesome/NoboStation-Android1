// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.metallic.chiaki.common.ext.alertDialogBuilder
import com.pylux.stream.R
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Downloads the APK of a GitHub release and hands it to Android's package installer, so an update
 * doesn't mean a trip to the browser. Android always shows its own "Update?" confirmation: an app
 * can't install silently. Updates only install over the existing app when they carry the same
 * signing key and a higher versionCode, which the release workflow guarantees.
 */
object ApkUpdater
{
	private const val TAG = "ApkUpdater"
	private const val DIR = "apk_update" // must be in sync with res/xml/filepaths.xml

	private fun dir(context: Context) = File(context.cacheDir, DIR)

	/** One file per version, so a finished background download is recognised and reused. */
	private fun apkFile(context: Context, version: String) =
		File(dir(context), "nobostation-" + version.replace(Regex("[^0-9A-Za-z._-]"), "_") + ".apk")

	/** The already-downloaded, verified APK for [version], or null. */
	fun downloadedApk(context: Context, version: String): File?
	{
		val file = apkFile(context, version)
		if (!file.isFile) return null
		return try { checkApk(context, file); file } catch (e: Exception) { file.delete(); null }
	}

	/** Deletes every downloaded update (after installing, or when there is nothing newer). */
	fun clearDownloads(context: Context)
	{
		dir(context).listFiles()?.forEach { it.delete() }
	}

	/** Downloads and verifies [release]'s APK without any UI (used by the background updater).
	 *  Reuses a finished earlier download. Throws on failure. */
	fun downloadQuietly(context: Context, release: UpdateNotifier.Release, onProgress: (Int) -> Unit): File
	{
		downloadedApk(context, release.version)?.let { return it }
		val url = release.apkUrl ?: throw IOException("release has no APK")
		val file = downloadTo(context, url, release.apkSize, release.version, AtomicBoolean(false), onProgress)
		checkApk(context, file)
		return file
	}

	/** Starts the update for [release]; falls back to the release page when it has no APK. */
	fun start(activity: Activity, release: UpdateNotifier.Release, fallbackUrl: String)
	{
		val apkUrl = release.apkUrl
		if (apkUrl.isNullOrBlank())
		{
			openPage(activity, fallbackUrl)
			return
		}
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls())
		{
			askInstallPermission(activity) { start(activity, release, fallbackUrl) }
			return
		}
		downloadedApk(activity, release.version)?.let {
			install(activity.applicationContext, it, activity, fallbackUrl) // already fetched in the background
			return
		}
		download(activity, release, apkUrl, fallbackUrl)
	}

	private fun openPage(context: Context, url: String)
	{
		try
		{
			context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
		}
		catch (e: Exception)
		{
			Log.w(TAG, "Couldn't open release page", e)
		}
	}

	/** Explains the "Install unknown apps" permission, opens its settings page and, when the user
	 *  comes back to [activity] with it granted, calls [onGranted]. */
	private fun askInstallPermission(activity: Activity, onGranted: () -> Unit)
	{
		activity.alertDialogBuilder()
			.setTitle(R.string.update_allow_installs_title)
			.setMessage(R.string.update_allow_installs_message)
			.setCancelable(false)
			.setPositiveButton(R.string.update_open_settings) { _, _ ->
				val app = activity.application
				val callbacks = object : Application.ActivityLifecycleCallbacks
				{
					override fun onActivityResumed(a: Activity)
					{
						if (a !== activity) return
						app.unregisterActivityLifecycleCallbacks(this)
						if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || a.packageManager.canRequestPackageInstalls())
							onGranted()
					}
					override fun onActivityPaused(a: Activity) {}
					override fun onActivityCreated(a: Activity, savedInstanceState: Bundle?) {}
					override fun onActivityStarted(a: Activity) {}
					override fun onActivityStopped(a: Activity) {}
					override fun onActivitySaveInstanceState(a: Activity, outState: Bundle) {}
					override fun onActivityDestroyed(a: Activity) { if (a === activity) app.unregisterActivityLifecycleCallbacks(this) }
				}
				app.registerActivityLifecycleCallbacks(callbacks)
				try
				{
					activity.startActivity(
						Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
					)
				}
				catch (e: Exception)
				{
					Log.w(TAG, "Couldn't open install permission settings", e)
					app.unregisterActivityLifecycleCallbacks(callbacks)
				}
			}
			.setNegativeButton(R.string.action_cancel, null)
			.show()
	}

	private fun download(activity: Activity, release: UpdateNotifier.Release, apkUrl: String, fallbackUrl: String)
	{
		val density = activity.resources.displayMetrics.density
		val pad = (24 * density).toInt()
		val label = TextView(activity).apply {
			text = activity.getString(R.string.update_downloading_message, release.version)
		}
		val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
			isIndeterminate = true
			max = 100
		}
		val content = LinearLayout(activity).apply {
			orientation = LinearLayout.VERTICAL
			setPadding(pad, pad, pad, 0)
			addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
			addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
		}
		val cancelled = AtomicBoolean(false)
		val dialog = activity.alertDialogBuilder()
			.setTitle(R.string.update_downloading_title)
			.setView(content)
			.setCancelable(false)
			.setNegativeButton(R.string.action_cancel) { _, _ -> cancelled.set(true) }
			.show()

		val appContext = activity.applicationContext
		Thread {
			try
			{
				val file = downloadTo(appContext, apkUrl, release.apkSize, release.version, cancelled) { percent ->
					activity.runOnUiThread {
						bar.isIndeterminate = false
						bar.progress = percent
					}
				}
				checkApk(appContext, file)
				activity.runOnUiThread {
					dismissQuietly(dialog)
					install(appContext, file, activity, fallbackUrl)
				}
			}
			catch (e: Exception)
			{
				Log.w(TAG, "Update failed", e)
				activity.runOnUiThread {
					dismissQuietly(dialog)
					if (!cancelled.get() && !activity.isFinishing && !activity.isDestroyed)
						showFailed(activity, e.message ?: e.javaClass.simpleName, fallbackUrl)
				}
			}
		}.start()
	}

	private fun dismissQuietly(dialog: AlertDialog)
	{
		try { dialog.dismiss() } catch (e: Exception) { Log.w(TAG, "dialog dismiss failed", e) }
	}

	private fun downloadTo(
		context: Context,
		apkUrl: String,
		expectedSize: Long,
		version: String,
		cancelled: AtomicBoolean,
		onProgress: (Int) -> Unit
	): File
	{
		dir(context).mkdirs()
		val finalFile = apkFile(context, version)
		// Written under another name first, so half a download is never mistaken for a finished one.
		val file = File(finalFile.parentFile, finalFile.name + ".part")
		file.delete()

		val connection = URL(apkUrl).openConnection() as HttpURLConnection
		try
		{
			connection.connectTimeout = 15_000
			connection.readTimeout = 30_000
			connection.instanceFollowRedirects = true
			connection.setRequestProperty("User-Agent", "NoboStation-Updater")
			connection.setRequestProperty("Accept-Encoding", "identity")
			val code = connection.responseCode
			if (code != HttpURLConnection.HTTP_OK)
				throw IOException("HTTP $code")
			val total = if (connection.contentLengthLong > 0) connection.contentLengthLong else expectedSize

			var lastPercent = -1
			var done = 0L
			connection.inputStream.use { input ->
				file.outputStream().use { output ->
					val buffer = ByteArray(64 * 1024)
					while (true)
					{
						if (cancelled.get())
							throw IOException("cancelled")
						val n = input.read(buffer)
						if (n < 0)
							break
						output.write(buffer, 0, n)
						done += n
						if (total > 0)
						{
							val percent = (done * 100 / total).toInt().coerceIn(0, 100)
							if (percent != lastPercent)
							{
								lastPercent = percent
								onProgress(percent)
							}
						}
					}
				}
			}
			if (total > 0 && file.length() != total)
				throw IOException("incomplete download")
			finalFile.delete()
			if (!file.renameTo(finalFile))
				throw IOException("couldn't save the download")
		}
		catch (e: Exception)
		{
			file.delete()
			throw e
		}
		finally
		{
			connection.disconnect()
		}
		return finalFile
	}

	/** Rejects anything that isn't a newer-or-equal build of this very app, before Android's
	 *  installer would reject it with a far less readable error. */
	private fun checkApk(context: Context, file: File)
	{
		val pm = context.packageManager
		val downloaded = pm.getPackageArchiveInfo(file.absolutePath, 0)
			?: throw IOException("the downloaded file isn't a valid APK")
		if (downloaded.packageName != context.packageName)
			throw IOException("the downloaded APK is for a different app")
		val installed = pm.getPackageInfo(context.packageName, 0)
		if (PackageInfoCompat.getLongVersionCode(downloaded) < PackageInfoCompat.getLongVersionCode(installed))
			throw IOException("the downloaded APK is older than the installed app")
	}

	private fun install(context: Context, file: File, activity: Activity, fallbackUrl: String)
	{
		try
		{
			val uri = FileProvider.getUriForFile(context, fileProviderAuthority, file)
			val intent = Intent(Intent.ACTION_VIEW)
				.setDataAndType(uri, "application/vnd.android.package-archive")
				.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
			context.startActivity(intent)
		}
		catch (e: Exception)
		{
			Log.w(TAG, "Couldn't start the installer", e)
			if (!activity.isFinishing && !activity.isDestroyed)
				showFailed(activity, e.message ?: e.javaClass.simpleName, fallbackUrl)
		}
	}

	private fun showFailed(activity: Activity, reason: String, fallbackUrl: String)
	{
		activity.alertDialogBuilder()
			.setTitle(R.string.update_failed_title)
			.setMessage(activity.getString(R.string.update_failed_message, reason))
			.setPositiveButton(R.string.update_open_release_page) { _, _ -> openPage(activity, fallbackUrl) }
			.setNegativeButton(R.string.action_cancel, null)
			.show()
	}
}
