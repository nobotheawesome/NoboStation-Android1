// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common

import android.app.Application

class NoboStationApplication : Application()
{
	override fun onCreate()
	{
		super.onCreate()
		ClockGuard.install(this)
		VersionGuard.install(this)
		UpdateCheckWorker.schedule(this)
		UpdateCheckWorker.checkNow(this)
		FavoriteStatusWorker.apply(this)
	}
}
