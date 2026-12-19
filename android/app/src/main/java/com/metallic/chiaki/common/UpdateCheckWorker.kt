// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pylux.stream.BuildConfig
import java.util.concurrent.TimeUnit

/** Checks GitHub for a newer release in the background, even with the app closed, and posts the
 *  update notification when there is one. Release builds only (local builds have no version). */
class UpdateCheckWorker(context: Context, params: WorkerParameters): CoroutineWorker(context, params)
{
	override suspend fun doWork(): Result
	{
		val current = BuildConfig.NOBOSTATION_RELEASE_VERSION
		if(current.isBlank())
			return Result.success()
		val latest = UpdateNotifier.fetchLatest() ?: return Result.success() // offline: try again next time
		val release = UpdateNotifier.newerRelease(current, latest)
		if(release == null)
		{
			ApkUpdater.clearDownloads(applicationContext) // up to date: drop any leftover installer file
			return Result.success()
		}
		if(UpdateNotifications.wasNotified(applicationContext, release.version))
			return Result.success()
		if(Preferences(applicationContext).autoUpdate && release.apkUrl != null)
			AutoUpdateWorker.enqueue(applicationContext, release)
		else
			UpdateNotifications.notifyIfNew(applicationContext, release)
		return Result.success()
	}

	companion object
	{
		private const val WORK_NAME = "update_check"

		/** One check right now (when the app starts), in addition to the 12-hourly schedule. */
		fun checkNow(context: Context)
		{
			if(BuildConfig.NOBOSTATION_RELEASE_VERSION.isBlank())
				return
			val request = androidx.work.OneTimeWorkRequestBuilder<UpdateCheckWorker>()
				.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
				.build()
			WorkManager.getInstance(context).enqueueUniqueWork("update_check_now", androidx.work.ExistingWorkPolicy.REPLACE, request)
		}

		fun schedule(context: Context)
		{
			if(BuildConfig.NOBOSTATION_RELEASE_VERSION.isBlank())
				return
			val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(12, TimeUnit.HOURS)
								.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
				.build()
			WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
		}
	}
}
