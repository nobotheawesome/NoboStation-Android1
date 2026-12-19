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
