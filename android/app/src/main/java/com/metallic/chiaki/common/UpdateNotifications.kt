// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.metallic.chiaki.main.MainActivity
import com.pylux.stream.R

/** Posts the "a new version is available" notification, once per version. */
object UpdateNotifications
{
	private const val CHANNEL_ID = "app_updates"
	private const val NOTIFICATION_ID = 4101
	private const val PREFS_NAME = "update_notifications"
	private const val KEY_LAST_NOTIFIED = "last_notified_version"
	/** Notification badge colour. */
	private const val BADGE_COLOR = 0xFF0051D4.toInt()

	private const val PROGRESS_CHANNEL_ID = "app_update_progress"
	private const val PROGRESS_NOTIFICATION_ID = 4102

	/** Whether the user was already told about (or had downloaded) [version]. */
	fun wasNotified(context: Context, version: String): Boolean =
		context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_LAST_NOTIFIED, null) == version

	private fun canPost(context: Context) =
		Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
			ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

	private fun ensureChannels(context: Context)
	{
		if(Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
			return
		val manager = context.getSystemService(NotificationManager::class.java)
		manager.createNotificationChannel(NotificationChannel(
			CHANNEL_ID, context.getString(R.string.update_notification_channel_name), NotificationManager.IMPORTANCE_DEFAULT))
		manager.createNotificationChannel(NotificationChannel(
			PROGRESS_CHANNEL_ID, context.getString(R.string.update_progress_channel_name), NotificationManager.IMPORTANCE_LOW))
	}

	private fun openAppIntent(context: Context): PendingIntent =
		PendingIntent.getActivity(
			context, 0,
			Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
			PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
		)

	/** Ongoing "Downloading update" notification; [percent] below 0 shows an indeterminate bar. */
	@SuppressLint("MissingPermission")
	fun showDownloadProgress(context: Context, version: String, percent: Int)
	{
		val appContext = context.applicationContext
		if(!canPost(appContext)) return
		ensureChannels(appContext)
		val notification = NotificationCompat.Builder(appContext, PROGRESS_CHANNEL_ID)
			.setSmallIcon(R.drawable.ic_stat_update)
			.setColor(BADGE_COLOR)
			.setContentTitle(appContext.getString(R.string.update_progress_title, version))
			.setContentText(if(percent >= 0) "$percent%" else appContext.getString(R.string.update_progress_starting))
			.setProgress(100, percent.coerceAtLeast(0), percent < 0)
			.setOngoing(true)
			.setOnlyAlertOnce(true)
			.setContentIntent(openAppIntent(appContext))
			.setPriority(NotificationCompat.PRIORITY_LOW)
			.build()
		try { NotificationManagerCompat.from(appContext).notify(PROGRESS_NOTIFICATION_ID, notification) }
		catch(e: SecurityException) { /* notifications turned off meanwhile */ }
	}

	fun cancelDownloadProgress(context: Context)
	{
		NotificationManagerCompat.from(context.applicationContext).cancel(PROGRESS_NOTIFICATION_ID)
	}

	/** "Update ready to install" — tapping installs straight away when this app may install
	 *  packages, otherwise opens the app, whose update prompt then walks through the permission. */
	@SuppressLint("MissingPermission")
	fun notifyReadyToInstall(context: Context, release: UpdateNotifier.Release, apk: java.io.File)
	{
		val appContext = context.applicationContext
		cancelDownloadProgress(appContext)
		if(!canPost(appContext)) return
		ensureChannels(appContext)
		val tapIntent: PendingIntent =
			try
			{
				if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !appContext.packageManager.canRequestPackageInstalls())
					openAppIntent(appContext)
				else
				{
					val uri = androidx.core.content.FileProvider.getUriForFile(appContext, fileProviderAuthority, apk)
					val install = Intent(Intent.ACTION_VIEW)
						.setDataAndType(uri, "application/vnd.android.package-archive")
						.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
					PendingIntent.getActivity(appContext, 1, install, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
				}
			}
			catch(e: Exception)
			{
				openAppIntent(appContext)
			}
		val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
			.setSmallIcon(R.drawable.ic_stat_update)
			.setColor(BADGE_COLOR)
			.setContentTitle(appContext.getString(R.string.update_ready_title, release.version))
			.setContentText(appContext.getString(R.string.update_ready_text))
			.setContentIntent(tapIntent)
			.setAutoCancel(true)
			.setPriority(NotificationCompat.PRIORITY_DEFAULT)
			.build()
		try
		{
			NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID, notification)
			appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_LAST_NOTIFIED, release.version).apply()
		}
		catch(e: SecurityException) { /* notifications turned off meanwhile */ }
	}

	@SuppressLint("MissingPermission") // checked just below; also fine to be denied
	fun notifyIfNew(context: Context, release: UpdateNotifier.Release)
	{
		val appContext = context.applicationContext
		if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
			ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
			return
		val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
		if(prefs.getString(KEY_LAST_NOTIFIED, null) == release.version)
			return

		if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
		{
			val channel = NotificationChannel(
				CHANNEL_ID,
				appContext.getString(R.string.update_notification_channel_name),
				NotificationManager.IMPORTANCE_DEFAULT
			)
			appContext.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
		}

		val intent = Intent(appContext, MainActivity::class.java)
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
		val pendingIntent = PendingIntent.getActivity(
			appContext, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
		)
		val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
			.setSmallIcon(R.drawable.ic_stat_update)
			.setColor(BADGE_COLOR)
			.setContentTitle(appContext.getString(R.string.update_notification_title, release.version))
			.setContentText(appContext.getString(R.string.update_notification_text))
			.setContentIntent(pendingIntent)
			.setAutoCancel(true)
			.setPriority(NotificationCompat.PRIORITY_DEFAULT)
			.build()
		try
		{
			NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID, notification)
			prefs.edit().putString(KEY_LAST_NOTIFIED, release.version).apply()
		}
		catch(e: SecurityException)
		{
			// Notifications turned off after the check above; nothing to do.
		}
	}
}
