package com.nfcalarmclock.alarm.options.googlehome

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.system.NacLifecycleService
import com.nfcalarmclock.system.addAlarm
import com.nfcalarmclock.system.getAlarm
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Run the Google Home actions of an alarm, a set time before the alarm goes off.
 */
class NacGoogleHomeService
	: NacLifecycleService()
{

	/**
	 * Called when the service is bound.
	 */
	override fun onBind(intent: Intent): IBinder?
	{
		// Super
		super.onBind(intent)

		return null
	}

	/**
	 * Called when the service is started.
	 */
	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int
	{
		// Super
		super.onStartCommand(intent, flags, startId)

		NacLog.i("Starting Google Home service")

		// Get the alarm
		val alarm = intent?.getAlarm()

		// Create the notification and start the service in the foreground. This must be
		// done even if there is nothing to run, since the service was started as a
		// foreground service
		val notification = NacGoogleHomeNotification(this, alarm ?: NacAlarm())

		showForegroundNotification {
			startForeground(notification.id, notification.build())
		}

		// Get the actions to run
		val actions = NacGoogleHomeAction.listFromJson(alarm?.googleHomeActions ?: "")
			.filter { it.hasChanges }

		// Nothing to run
		if ((alarm == null) || !alarm.shouldUseGoogleHome || actions.isEmpty() || !NacGoogleHome.IS_SUPPORTED)
		{
			NacLog.i("No Google Home actions to run")
			stopThisService()
			return START_NOT_STICKY
		}

		// Keep the CPU awake while the actions run
		val wakeLock = acquireWakeLock(TIMEOUT_SEC + 10, "NFC Alarm Clock:NacGoogleHomeService")

		// Run the actions
		lifecycleScope.launch {

			val numFailed = withTimeoutOrNull(TIMEOUT_SEC * 1000L) {
				NacGoogleHome.runActions(this@NacGoogleHomeService, actions)
			} ?: actions.size

			NacLog.i("Google Home actions done. Failed=$numFailed/${actions.size}")

			// Stop the service
			stopThisService()

			// Show a notification if anything failed
			if (numFailed > 0)
			{
				showFailedNotification(alarm)
			}

			// Release the wakelock
			if (wakeLock.isHeld)
			{
				wakeLock.release()
			}

		}

		return START_NOT_STICKY
	}

	/**
	 * Show a notification saying that the Google Home actions failed.
	 */
	private fun showFailedNotification(alarm: NacAlarm)
	{
		// Notification permission is needed on API 33+
		if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
			&& (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED))
		{
			return
		}

		// Show the notification
		val notification = NacGoogleHomeNotification(this, alarm, failed = true)

		NotificationManagerCompat.from(this).notify(notification.id, notification.build())
	}

	companion object
	{

		/**
		 * Max time to wait for all actions to run. [Units: sec]
		 */
		private const val TIMEOUT_SEC = 60

		/**
		 * Create an intent that will be used to start the foreground Google Home service.
		 *
		 * @param context A context.
		 * @param alarm   An alarm.
		 *
		 * @return The foreground service intent.
		 */
		fun getStartIntent(context: Context, alarm: NacAlarm?): Intent
		{
			return Intent(context, NacGoogleHomeService::class.java)
				.addAlarm(alarm)
		}

	}

}
