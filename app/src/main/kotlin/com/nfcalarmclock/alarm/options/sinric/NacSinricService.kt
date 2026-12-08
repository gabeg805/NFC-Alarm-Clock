package com.nfcalarmclock.alarm.options.sinric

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
import com.nfcalarmclock.system.NacLifecycleService
import com.nfcalarmclock.system.addAlarm
import com.nfcalarmclock.system.getAlarm
import com.nfcalarmclock.view.toast
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Trigger the Sinric Pro switch of an alarm, a set time before the alarm goes off.
 */
class NacSinricService
	: NacLifecycleService()
{

	/**
	 * Runs one trigger at a time, since they use the same switch.
	 */
	private val mutex = Mutex()

	/**
	 * Number of triggers that are running or waiting to run.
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

		// Get the alarm, or whether this is a test
		val alarm = intent?.getAlarm()
		val isTest = intent?.getBooleanExtra(EXTRA_TEST, false) ?: false

		NacLog.i("Starting Sinric Pro service. Test=$isTest")

		// Create the notification and start the service in the foreground. This must be
		// done even if there is nothing to run, since the service was started as a
		// foreground service
		val notification = NacSinricNotification(this, alarm ?: NacAlarm())

		showForegroundNotification {
			startForeground(notification.id, notification.build())
		}

		// Nothing to run
		if (!isTest && ((alarm == null) || !alarm.shouldUseSinric))
		{
			NacLog.i("Sinric Pro is off for this alarm")
			stopIfDone()
			return START_NOT_STICKY
		}

		// Keep the CPU awake while the trigger runs. It may wait for another one first
		val wakeLock = acquireWakeLock(2*(NacSinric.TIMEOUT_SEC + 15), "NFC Alarm Clock:NacSinricService")

		numRunning++

		lifecycleScope.launch {

			try
			{
				val trigger = if (isTest) NacSinricTrigger.TEST else NacSinricTrigger.BEFORE_ALARM
				val error = mutex.withLock {
					NacSinric.run(this@NacSinricService, alarm, trigger)
				}

				when
				{
					// Test: say how it went
					isTest -> toast(this@NacSinricService,
						if (error == null) getString(R.string.message_sinric_test_done)
						else "${getString(R.string.message_sinric_failed)}: $error")

					// Say why it failed. Nothing is shown when it works
					error != null -> showFailedNotification(alarm!!, error)
				}
			}
			finally
			{
				if (isTest)
				{
					isTestRunning = false
				}

				// Stop the service, unless another trigger is still running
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
	 * Stop the service, if no trigger is running.
	 *
	 * Does not stop if another start is on its way, since stopping then would
	 * cancel the trigger of that start.
	 */
	private fun stopIfDone()
	{
		if ((numRunning == 0) && stopSelfResult(lastStartId))
		{
			ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
		}
	}

	/**
	 * Show why the trigger failed. Tapping it opens the logs.
	 */
	private fun showFailedNotification(alarm: NacAlarm, error: String)
	{
		// Notification permission is needed on API 33+
		if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
			&& (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED))
		{
			return
		}

		val notification = NacSinricNotification(this, alarm, error)

		NotificationManagerCompat.from(this).notify(notification.id, notification.build())
	}

	companion object
	{

		/**
		 * Whether to run a test now, instead of the trigger of an alarm.
		 */
		private const val EXTRA_TEST = "com.nfcalarmclock.EXTRA_SINRIC_TEST"

		/**
		 * Whether a test is running.
		 */
		@Volatile
		var isTestRunning = false
			private set

		/**
		 * Run a test now: the switch on, then off. The result is shown in a toast
		 * and saved in the logs.
		 *
		 * @return False if a test is already running.
		 */
		fun startTest(context: Context): Boolean
		{
			if (isTestRunning)
			{
				return false
			}

			isTestRunning = true

			val intent = Intent(context, NacSinricService::class.java)
				.putExtra(EXTRA_TEST, true)

			try
			{
				ContextCompat.startForegroundService(context, intent)
			}
			catch (e: Exception)
			{
				NacLog.e("Unable to start the Sinric Pro test", e)
				isTestRunning = false
				toast(context, "${context.getString(R.string.message_sinric_failed)}: ${e.javaClass.simpleName}")
			}

			return true
		}

		/**
		 * Create an intent that will be used to start the foreground Sinric Pro
		 * service.
		 *
		 * @param context A context.
		 * @param alarm   An alarm.
		 *
		 * @return The foreground service intent.
		 */
		fun getStartIntent(context: Context, alarm: NacAlarm?): Intent
		{
			return Intent(context, NacSinricService::class.java)
				.addAlarm(alarm)
		}

	}

}
