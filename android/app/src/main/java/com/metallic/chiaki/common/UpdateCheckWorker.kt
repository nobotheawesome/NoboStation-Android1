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
		val release = UpdateNotifier.newerRelease(current, UpdateNotifier.fetchLatest())
		if(release != null)
			UpdateNotifications.notifyIfNew(applicationContext, release)
		return Result.success()
	}

	companion object
	{
		private const val WORK_NAME = "update_check"

		fun schedule(context: Context)
		{
			if(BuildConfig.NOBOSTATION_RELEASE_VERSION.isBlank())
				return
			val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(12, TimeUnit.HOURS)
				.setInitialDelay(1, TimeUnit.HOURS)
				.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
				.build()
			WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
		}
	}
}
