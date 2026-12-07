package com.nfcalarmclock.alarm.options.googlehome

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.system.NacLifecycleService
import com.nfcalarmclock.system.addAlarm
import com.nfcalarmclock.system.getAlarm
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Run the Google Home actions of an alarm: a set time before the alarm goes off,
 * or when it goes off.
 */
class NacGoogleHomeService
	: NacLifecycleService()
{

	/**
	 * Runs one set of actions at a time, so the actions of before the alarm
	 * finish before the ones of when it goes off.
	 */
	private val mutex = Mutex()

	/**
	 * Number of sets of actions that are running or waiting to run.
	 */
	private var numRunning = 0

	/**
	 * ID of the last start of the service.
	 */
	private var lastStartId = 0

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

		lastStartId = startId

		// Get the alarm, and when this is running
		val alarm = intent?.getAlarm()
		val atAlarm = intent?.getBooleanExtra(EXTRA_AT_ALARM, false) ?: false

		NacLog.i("Starting Google Home service. At alarm=$atAlarm")

		// Create the notification and start the service in the foreground. This must be
		// done even if there is nothing to run, since the service was started as a
		// foreground service
		val notification = NacGoogleHomeNotification(this, alarm ?: NacAlarm(), atAlarm)

		showForegroundNotification {
			startForeground(notification.id, notification.build())
		}

		// Get the actions to run
		val actions = NacGoogleHomeAction.listFromJson(alarm?.googleHomeActions ?: "")
			.filter { it.hasChanges && (it.atAlarm == atAlarm) }

		// Nothing to run
		if ((alarm == null) || !alarm.shouldUseGoogleHome || actions.isEmpty() || !NacGoogleHome.IS_SUPPORTED)
		{
			NacLog.i("No Google Home actions to run")
			stopIfDone()
			return START_NOT_STICKY
		}

		// Keep the CPU awake while the actions run. They may wait for another set
		// of actions first
		val wakeLock = acquireWakeLock(2*TIMEOUT_SEC + 10, "NFC Alarm Clock:NacGoogleHomeService")

		// Run the actions
		numRunning++

		lifecycleScope.launch {

			try
			{
				val results = mutex.withLock {
					withTimeoutOrNull(TIMEOUT_SEC * 1000L) {
						NacGoogleHome.runActions(this@NacGoogleHomeService, actions)
					} ?: NacGoogleHomeResult.allFailed(actions, "Timed out after $TIMEOUT_SEC s")
				}

				NacLog.i("Google Home actions done. Failed=${results.count { !it.isSuccess }}/${actions.size}")

				// Save the details for the logs screen
				val trigger = if (atAlarm) NacGoogleHomeTrigger.AT_ALARM else NacGoogleHomeTrigger.BEFORE_ALARM

				NacGoogleHomeRunLog.record(this@NacGoogleHomeService, alarm, trigger, results)

				// Show what was done to each device
				showResultNotification(alarm, atAlarm, results)
			}
			finally
			{
				// Stop the service, unless other actions are still running
				numRunning--
				stopIfDone()

				// Release the wakelock
				if (wakeLock.isHeld)
				{
					wakeLock.release()
				}
			}

		}

		return START_NOT_STICKY
	}

	/**
	 * Stop the service, if no actions are running.
	 *
	 * Does not stop if another start is on its way, e.g. the alarm goes off
	 * right when the actions of before the alarm finish. Stopping then would
	 * cancel the actions of that start.
	 */
	private fun stopIfDone()
	{
		if ((numRunning == 0) && stopSelfResult(lastStartId))
		{
			ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
		}
	}

	/**
	 * Show one notification for the actions that just ran: a line for each
	 * device, with what was done to it, or that it failed.
	 */
	private fun showResultNotification(
		alarm: NacAlarm,
		atAlarm: Boolean,
		results: List<NacGoogleHomeResult>)
	{
		val useFahrenheit = NacSharedPreferences(this).shouldGoogleHomeUseFahrenheit
		val lines = results.map { r ->
			val text = if (r.isSuccess)
			{
				NacGoogleHomeText.getSummary(this, r.action, useFahrenheit)
			}
			else
			{
				getString(R.string.word_failed)
			}

			"${r.action.deviceName}: $text"
		}
		val hasFailed = results.any { !it.isSuccess }

		// Notification permission is needed on API 33+
		if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
			&& (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED))
		{
			return
		}

		// Show the notification
		val notification = NacGoogleHomeNotification(this, alarm, atAlarm, result = lines, hasFailed = hasFailed)

		NotificationManagerCompat.from(this).notify(notification.id, notification.build())
	}

	companion object
	{

		/**
		 * Max time to wait for all actions to run. [Units: sec]
		 */
		private const val TIMEOUT_SEC = 60

		/**
		 * Whether to run the actions of when the alarm goes off, instead of the
		 * ones that run before it.
		 */
		private const val EXTRA_AT_ALARM = "com.nfcalarmclock.EXTRA_GOOGLE_HOME_AT_ALARM"

		/**
		 * Create an intent that will be used to start the foreground Google Home
		 * service, to run the actions of before the alarm.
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

		/**
		 * Whether an alarm has actions to run.
		 *
		 * @param atAlarm Whether to check the actions of when the alarm goes off,
		 *   or the ones that run before it.
		 */
		fun hasActions(alarm: NacAlarm, atAlarm: Boolean): Boolean
		{
			return NacGoogleHome.IS_SUPPORTED
				&& alarm.shouldUseGoogleHome
				&& NacGoogleHomeAction.listFromJson(alarm.googleHomeActions)
					.any { it.hasChanges && (it.atAlarm == atAlarm) }
		}

		/**
		 * Run the actions of when the alarm goes off, if there are any.
		 */
		fun startAtAlarm(context: Context, alarm: NacAlarm)
		{
			// Nothing to run
			if (!hasActions(alarm, atAlarm = true))
			{
				return
			}

			val intent = getStartIntent(context, alarm)
				.putExtra(EXTRA_AT_ALARM, true)

			// The alarm must go off even if this is unable to start
			try
			{
				ContextCompat.startForegroundService(context, intent)
			}
			catch (e: Exception)
			{
				NacLog.e("Unable to start the Google Home service", e)
			}
		}

	}

}
