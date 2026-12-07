package com.nfcalarmclock.alarm.activealarm

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.PowerManager.WakeLock
import android.os.UserManager
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.nfcalarmclock.BuildConfig
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.NacAlarmRepository
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.alarm.options.dismissoptions.NacDismissEarlyService
import com.nfcalarmclock.alarm.options.googlehome.NacGoogleHomeService
import com.nfcalarmclock.alarm.options.missedalarm.NacMissedAlarmNotification
import com.nfcalarmclock.alarm.options.upcomingreminder.NacUpcomingReminderService
import com.nfcalarmclock.alarm.options.volume.NacVolumeManager
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.nfc.NacDisableNfcJustScannedFlagService
import com.nfcalarmclock.nfc.toNfcIdList
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.statistics.NacAlarmStatisticRepository
import com.nfcalarmclock.system.NacLifecycleService
import com.nfcalarmclock.system.addAlarm
import com.nfcalarmclock.system.disableActivityAlias
import com.nfcalarmclock.system.enableActivityAlias
import com.nfcalarmclock.system.getAlarm
import com.nfcalarmclock.system.scheduler.NacScheduler
import com.nfcalarmclock.view.quickToast
import com.nfcalarmclock.view.toast
import com.nfcalarmclock.widget.refreshAllWidgets
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import javax.inject.Inject

/**
 * Service to allow an alarm to be run.
 */
@UnstableApi
@AndroidEntryPoint
class NacActiveAlarmService
	: NacLifecycleService()
{

	/**
	 * Local binder class that can return the service.
	 */
	inner class NacLocalBinder
		: Binder()
	{

		/**
		 * Return this instance of this service so clients can call public methods.
		 */
		fun getService(): NacActiveAlarmService = this@NacActiveAlarmService

	}

	/**
	 * Alarm repository.
	 */
	@Inject
	lateinit var alarmRepository: NacAlarmRepository

	/**
	 * Statistic view model.
	 */
	@Inject
	lateinit var statisticRepository: NacAlarmStatisticRepository

	/**
	 * Binder given to clients.
	 */
	private val binder: NacLocalBinder = NacLocalBinder()

	/**
	 * Shared preferences.
	 */
	private val sharedPreferences: NacSharedPreferences by lazy { NacSharedPreferences(this) }

	/**
	 * Action of the intent that started the service.
	 */
	private var intentAction: String = ""

	/**
	 * Wakelock.
	 */
	private var wakeLock: WakeLock? = null

	/**
	 * Alarm.
	 */
	private var alarm: NacAlarm? = null

	/**
	 * Wakeup process that: plays music, vibrates the phone, etc.
	 */
	private var wakeupProcess: NacWakeupProcess? = null

	/**
	 * Delay the wakeup process to ensure that the activity is shown before playing
	 * audio.
	 */
	private val wakeupProcessDelayHandler: Handler by lazy { Handler(mainLooper) }

	/**
	 * Automatically dismiss the alarm in case it does not get dismissed.
	 */
	private val autoDismissHandler: Handler by lazy { Handler(mainLooper) }

	/**
	 * Automatically snooze the alarm, if desired by the user.
	 */
	private val autoSnoozeHandler: Handler by lazy { Handler(mainLooper) }

	/**
	 * Time that the service was started, in milliseconds.
	 */
	private var startTime: Long = 0

	/**
	 * Attempt to snooze.
	 */
	fun attemptSnooze()
	{
		// Check if can snooze
		if (alarm!!.canSnooze)
		{
			snooze()
		}
		// Unable to snooze the alarm
		else
		{
			// Show a toast saying the alarm could not be snoozed
			lifecycleScope.launch {
				withContext(Dispatchers.Main)
				{
					NacLog.w("Unable to snooze alarm")
					quickToast(this@NacActiveAlarmService, R.string.error_message_snooze)
				}
			}
		}
	}

	/**
	 * Run cleanup.
	 */
	@UnstableApi
	private fun cleanup()
	{
		NacLog.i("Cleaning up active alarm service")

		// Clean the wakeup process
		wakeupProcess?.cleanup()

		// Cleanup the auto dismiss and snooze handler
		wakeupProcessDelayHandler.removeCallbacksAndMessages(null)
		autoDismissHandler.removeCallbacksAndMessages(null)
		autoSnoozeHandler.removeCallbacksAndMessages(null)

		// Check if a wake lock is held
		if (wakeLock?.isHeld == true)
		{
			// Cleanup the wake lock
			wakeLock?.release()
		}

		// Clear the currently playing media in the shared preference
		sharedPreferences.currentPlayingAlarmMedia = ""
		sharedPreferences.isSelectedMediaForAlarmNotAvailable = false
	}

	/**
	 * Dismiss the alarm.
	 *
	 * This will finish the service.
	 */
	@UnstableApi
	fun dismiss(usedNfc: Boolean = false, wasMissed: Boolean = false)
	{
		// Update the alarm
		lifecycleScope.launch {

			NacLog.i("Dismissing active alarm service")

			// Dismiss the alarm
			alarm!!.dismiss()

			// Check if the alarm missed and had to be dismissed via auto
			// dismiss
			if (wasMissed)
			{
				// Write the missed alarm to the statistics table
				statisticRepository.insertMissed(alarm)
			}
			// Alarm was dismissed normally
			else
			{
				// Write the dismissed alarm to the statistics table (used NFC)
				statisticRepository.insertDismissed(alarm, usedNfc)
			}

			// Delete the alarm after it is dismissed and cancel any subsequent alarms.
			// This will also write to the stats table
			if (alarm!!.shouldDeleteAfterDismissed)
			{
				NacLog.i("Deleting active alarm after dismiss")
				alarmRepository.delete(alarm!!)
				statisticRepository.insertDeleted(alarm)
				NacScheduler.cancel(this@NacActiveAlarmService, alarm!!)
			}
			// Update and reschedule the alarm
			else
			{
				alarmRepository.update(alarm!!)
				NacScheduler.update(this@NacActiveAlarmService, alarm!!)
			}

			// Save the next alarm
			saveNextAlarm()

			// Set the NFC just scanned flag
			sharedPreferences.wasNfcJustScannedToDismiss = usedNfc

			// Clear the dismiss early notification
			NacDismissEarlyService.stopService(this@NacActiveAlarmService, alarm)

			// Disable the NFC just scanned flag (after a delay)
			if (usedNfc)
			{
				NacDisableNfcJustScannedFlagService.startService(this@NacActiveAlarmService)
			}

			// Restart any other active alarm or stop the service
			restartOtherActiveAlarmOrStop(R.string.message_alarm_dismiss)

			// Refresh widgets
			val userManager = getSystemService(USER_SERVICE) as UserManager

			if (userManager.isUserUnlocked)
			{
				refreshAllWidgets(this@NacActiveAlarmService)
			}
			// Device is most likely locked so widgets are unavailable
			else
			{
				NacLog.w("Device is locked so cannot refresh widgets")
			}

		}
	}

	/**
	 * Check if a new service was started.
	 *
	 * @param intentAlarm An alarm from an intent.
	 * @param action The action from an intent.
	 *
	 * @return True if a new service was started, and False otherwise.
	 */
	private fun isNewServiceStarted(
		intentAlarm: NacAlarm?,
		action: String
	): Boolean
	{
		return ((alarm != null)
			&& (intentAlarm != null)
			&& (action == ACTION_START_SERVICE))
	}

	/**
	 * Service is binding.
	 */
	override fun onBind(intent: Intent): IBinder
	{
		// Super
		super.onBind(intent)

		NacLog.i("Binding the active alarm service")

		return binder
	}

	/**
	 * Called when the service is created.
	 */
	@UnstableApi
	override fun onCreate()
	{
		// Super
		super.onCreate()

		NacLog.i("Creating the active alarm service")

		// Enable the activity alias so that tapping an NFC tag will open the main
		// activity
		enableActivityAlias(this)

		// Set the previous app version as the current version, if it is not set
		if (sharedPreferences.previousAppVersion.isEmpty())
		{
			sharedPreferences.previousAppVersion = BuildConfig.VERSION_NAME
		}
	}

	/**
	 * Called when the service is destroyed.
	 */
	@UnstableApi
	override fun onDestroy()
	{
		// Super
		super.onDestroy()

		NacLog.i("Destroying the active alarm service")

		// Disable the activity alias so that tapping an NFC tag will not do anything
		disableActivityAlias(this)

		// Skip the service, so just run the cleanup and return
		if (intentAction == ACTION_SKIP_SERVICE)
		{
			cleanup()
			return
		}

		// Stop the alarm activity
		NacActiveAlarmActivity.stopAlarmActivity(this)

		// Set the alarm as not active and update the alarm
		lifecycleScope.launch {
			if (alarm != null)
			{
				alarm!!.isActive = false
				alarmRepository.update(alarm!!)
			}
		}

		// Cleanup everything
		cleanup()
	}

	/**
	 * Called when the service is started.
	 */
	@UnstableApi
	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int
	{
		// Super
		super.onStartCommand(intent, flags, startId)

		NacLog.i("Starting the active alarm service")

		// Setup the service
		setupActiveAlarmService(intent)

		// Clear the upcoming reminder notification. Normally this would only show up if not
		// skipping, but if airplane mode can skip alarms, it is possible that an upcoming
		// reminder is visible
		NacUpcomingReminderService.stopService(this, alarm)

		// Show active alarm notification when NOT skipping the alarm
		if (intentAction != ACTION_SKIP_SERVICE)
		{
			showActiveAlarmNotification()
		}

		NacLog.i("Preparing active alarm service. Action=$intentAction")

		// Check the intent action
		when (intentAction)
		{

			// Alarms are equal. Start the alarm activity
			ACTION_EQUAL_ALARMS ->
			{
				NacActiveAlarmActivity.startAlarmActivity(this, alarm!!)
				return START_STICKY

			}

			// Legacy check to see if the alarm should be skipped
			ACTION_SKIP_SERVICE ->
			{
				// Show the skip notification
				showSkipAlarmNotification()

				lifecycleScope.launch {

					NacLog.i("Skipping alarm")

					// Skip the alarm
					alarm!!.skipAlarm()
					alarmRepository.update(alarm!!)
					NacScheduler.update(this@NacActiveAlarmService, alarm!!)

					// Stop the service
					super.stopSelf()

				}

				return START_NOT_STICKY
			}

			// Start the service
			ACTION_START_SERVICE ->
			{
				startActiveAlarmService()
				return START_STICKY
			}

			// Stop the service
			ACTION_STOP_SERVICE -> stopThisService()

			// Dismiss
			ACTION_DISMISS_ALARM -> dismiss()

			// Dismiss with NFC
			ACTION_DISMISS_ALARM_WITH_NFC -> dismiss(usedNfc = true)

			// Snooze
			ACTION_SNOOZE_ALARM -> attemptSnooze()

			// The default case if things go wrong
			else -> stopThisService()

		}

		return START_NOT_STICKY
	}

	/**
	 * Restart any other active alarm that may be set, or show a toast and stop the
	 * service.
	 */
	private suspend fun restartOtherActiveAlarmOrStop(messageId: Int)
	{
		// Try and find an active alarm, ordered by the one that has been active the
		// longest
		val activeAlarm = alarmRepository.getActiveAlarm()

		// Active alarm was found
		if (activeAlarm != null)
		{
			NacLog.i("Restarting active alarm service with another alarm")

			// Start the alarm service for the active alarm
			startAlarmService(this, activeAlarm)
		}
		// No other active alarm
		else
		{
			// Show toast that the alarm was snoozed/dismissed and stop the service
			withContext(Dispatchers.Main) {
				NacLog.i("No other active alarms. Stopping service")
				quickToast(this@NacActiveAlarmService, messageId)
				stopThisService()
			}
		}
	}

	/**
	 * Save the next alarm.
	 *
	 * This will only do something if the shared preference to do so is set.
	 */
	private suspend fun saveNextAlarm(snoozeCal: Calendar? = null)
	{
		// Check if should save the app's next alarm or if any system alarm is used
		if (sharedPreferences.appShouldSaveNextAlarm)
		{
			// Save the next alarm information
			val allAlarms = alarmRepository.getAllAlarms()
			sharedPreferences.saveNextAlarm(allAlarms, snoozeCal = snoozeCal)
		}
	}

	/**
	 * Setup the service by getting the action, setting up the alarm, and showing the
	 * notification.
	 */
	@UnstableApi
	private fun setupActiveAlarmService(intent: Intent?)
	{
		// Set the intent action
		intentAction = intent?.action ?: ""

		// Attempt to get the alarm from the intent
		val intentAlarm = intent?.getAlarm()

		// Airplane mode share preference is set
		if ((intentAlarm != null) && sharedPreferences.shouldToggleAlarmsWithAirplaneMode)
		{
			// Get the airplane mode state
			val airplaneModeState = Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON) != 0

			NacLog.i("Airplane mode state=$airplaneModeState")

			// Airplane mode is enabled. Skip this alarm
			if (airplaneModeState)
			{
				intentAction = ACTION_SKIP_SERVICE
				alarm = intentAlarm
				alarm!!.shouldSkipNextAlarm = true

				// Show toast
				toast(this, R.string.message_skip_airplane_mode_alarm)
				return
			}
		}

		// New service was started
		if (isNewServiceStarted(intentAlarm, intentAction))
		{
			// Alarms are equal. Set the action to indicate this
			if (intentAlarm!! == alarm)
			{
				intentAction = ACTION_EQUAL_ALARMS
				return
			}
			// Update the active time of the current alarm
			else
			{
				updateTimeActiveOfCurrentAlarm()
			}
		}

		// Set the new alarms for this service
		if (intentAlarm != null)
		{
			alarm = intentAlarm
		}

		// No alarm found, so set the action to stop the service
		if (alarm == null)
		{
			NacLog.w("Unable to find alarm in active alarm service intent")
			intentAction = ACTION_STOP_SERVICE
		}
	}

	/**
	 * Show the notification.
	 *
	 * Note: This can still be run with a null alarm.
	 */
	private fun showActiveAlarmNotification()
	{
		// Create the active alarm notification
		val notification = NacActiveAlarmNotification(this, alarm)

		// Start the service in the foreground
		showForegroundNotification {
			startForeground(notification.id, notification.build())
		}

		NacLog.i("Showing active alarm notification in active alarm service")
	}

	/**
	 * Show the notification when an alarm is skipped.
	 */
	private fun showSkipAlarmNotification()
	{
		// Create the active alarm notification
		val notification = NacSkipAlarmNotification(this, alarm)

		// Start the service in the foreground
		showForegroundNotification {
			startForeground(notification.id, notification.build())
		}

		NacLog.i("Showing skip alarm notification in active alarm service")
	}

	/**
	 * Snooze the alarm.
	 *
	 * This will finish the service.
	 */
	@UnstableApi
	private fun snooze()
	{
		lifecycleScope.launch {

			// Snooze the alarm and get the next time to run the alarm again
			val cal = alarm!!.snooze()

			// Update the time the alarm was active
			alarm!!.timeActive += System.currentTimeMillis() - startTime
			alarm!!.nextAlarmTimeMillis = cal.timeInMillis

			NacLog.i("Snoozing the active alarm service: id=${alarm!!.id} | timeActive=${alarm!!.timeActive}")

			// Update the alarm, write to the stats table, and reschedule the alarm
			alarmRepository.update(alarm!!)
			statisticRepository.insertSnoozed(alarm, alarm!!.snoozeDuration.toLong())
			NacScheduler.update(this@NacActiveAlarmService, alarm!!, cal)

			// Save the next alarm
			saveNextAlarm(snoozeCal = cal)

			// Set flag to refresh the main activity
			sharedPreferences.shouldRefreshMainActivity = true

			// Restart any other active alarm or stop the service
			restartOtherActiveAlarmOrStop(R.string.message_alarm_snooze)

			// Refresh widgets
			val userManager = getSystemService(USER_SERVICE) as UserManager

			if (userManager.isUserUnlocked)
			{
				refreshAllWidgets(this@NacActiveAlarmService)
			}
			// Device is most likely locked so widgets are unavailable
			else
			{
				NacLog.w("Device is locked so cannot refresh widgets")
			}

		}
	}

	/**
	 * Start the service.
	 */
	@UnstableApi
	private fun startActiveAlarmService()
	{
		// Cleanup any resources
		cleanup()

		// Acquire the wakelock
		wakeLock = acquireWakeLock(alarm!!.autoDismissTime, WAKELOCK_TAG)

		NacLog.i("Starting active alarm activity from the service")

		// Start the alarm activity
		NacActiveAlarmActivity.startAlarmActivity(this, alarm!!)

		// Wait for auto dismiss and auto snooze
		waitForAutoDismiss()
		waitForAutoSnooze()

		// Start the wakeup process
		startWakeupProcess()

		// Run the Google Home actions of when the alarm goes off. Not when it goes
		// off again after a snooze
		if (alarm!!.snoozeCount == 0)
		{
			NacGoogleHomeService.startAtAlarm(this, alarm!!)
		}

		// Set the active flag and reset the skip flag, then update the alarm
		lifecycleScope.launch {
			alarm!!.isActive = true
			alarm!!.shouldSkipNextAlarm = false

			alarmRepository.update(alarm!!)
		}

		// Alarm live data observer
		alarmRepository.findAlarmLiveData(alarm!!.id).observe(this) { a ->
			if (a?.currentNfcTagsNeededToDismiss?.isNotEmpty() == true)
			{
				NacLog.i("Updating current nfc tags: ${a.currentNfcTagsNeededToDismiss.toNfcIdList().size}")
				alarm!!.currentNfcTagsNeededToDismiss = a.currentNfcTagsNeededToDismiss
			}
		}

	}

	/**
	 * Start the wakeup process.
	 */
	private fun startWakeupProcess()
	{
		// Create the wakeup process
		wakeupProcess = NacWakeupProcess(this, lifecycleScope, alarm!!)

		// Add a volume key press listener so that the volume keys can dismiss/snooze the alarm
		if (alarm!!.shouldVolumeDismiss || alarm!!.shouldVolumeSnooze)
		{
			wakeupProcess!!.volumeManager.onVolumeKeyPressListener = NacVolumeManager.OnVolumeKeyPressListener {

				// Volume dismiss
				if (alarm!!.shouldVolumeDismiss)
				{
					// Unable to dismiss NFC alarm with volume press
					if (alarm!!.shouldUseNfc)
					{
						NacLog.e("Unable to dismiss NFC alarm with a volume press")
						quickToast(this, R.string.error_message_unable_to_volume_dismiss_nfc_alarm)
					}
					// Dismiss regular alarm with volume press
					else
					{
						NacLog.i("Volume press to dismiss the alarm")
						dismissAlarmService(this, alarm)
					}
				}
				// Volume snooze
				else
				{
					NacLog.i("Volume press to (attempt) snooze the alarm")
					snoozeAlarmService(this, alarm)
				}

			}
		}

		// Start the wakeup process after a delay of 1 sec. With Android 15, possibly
		// earlier versions as well, need to ensure that the activity is in focus before
		// trying to request audio focus, otherwise any media or TTS will fail
		wakeupProcessDelayHandler.postDelayed({
			NacLog.i("Starting the wakeup process from the active alarm service")
			wakeupProcess!!.start()
		}, 1000)
	}

	/**
	 * Update the active time of the current alarm.
	 */
	private fun updateTimeActiveOfCurrentAlarm()
	{
		val currentStartTime = startTime
		val currentAlarm = alarm!!

		lifecycleScope.launch {

			// Check if the service has started
			if (currentStartTime != 0L)
			{
				// Set the time that the alarm was active. Do not set the
				// alarm as inactive though because then it will not go off
				// again. It should go off again because the alarm has not
				// been finished being interacted with
				currentAlarm.timeActive += System.currentTimeMillis() - currentStartTime

				// Update the alarm
				alarmRepository.update(currentAlarm)
			}

		}
	}

	/**
	 * Wait in the background until the activity needs to auto dismiss the
	 * alarm.
	 *
	 * Auto dismiss a bit early to avoid the race condition between a new alarm
	 * starting at the same time that the alarm will auto-dismiss.
	 */
	@UnstableApi
	private fun waitForAutoDismiss()
	{
		// Set the start time
		startTime = System.currentTimeMillis()

		// Check if should not auto dismiss
		if (!alarm!!.shouldAutoDismiss || (alarm!!.autoDismissTime == 0))
		{
			return
		}

		// Amount of time until the alarm is automatically dismissed
		val delay = alarm!!.autoDismissTime*1000L - alarm!!.timeActive - 750

		// Automatically dismiss the alarm
		autoDismissHandler.postDelayed({

			// Show the missed alarm notification
			if (sharedPreferences.missedAlarmNotification)
			{
				// Create the missed alarm notification
				val notification = NacMissedAlarmNotification(
					this@NacActiveAlarmService, alarm!!)

				// Show the notification
				if ((Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
					|| (ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
						== PackageManager.PERMISSION_GRANTED))
				{
					val notificationManager = NotificationManagerCompat.from(this)
					notificationManager.notify(notification.id, notification.build())
				}
			}

			NacLog.i("Auto dismiss the active alarm service")

			// Auto dismiss the alarm. This will stop the service
			dismiss(wasMissed = true)

		}, delay)
	}

	/**
	 * Wait in the background until the activity needs to auto snooze the
	 * alarm.
	 *
	 * Auto snooze a bit early to avoid the race condition between a new alarm
	 * starting at the same time that the alarm will auto-snooze.
	 */
	@UnstableApi
	private fun waitForAutoSnooze()
	{
		// Check if should not auto snooze or cannot snooze
		if (!alarm!!.shouldAutoSnooze || !alarm!!.canSnooze || (alarm!!.autoSnoozeTime == 0))
		{
			return
		}

		// Amount of time until the alarm is automatically snoozed
		val delay = alarm!!.autoSnoozeTime*1000L - 750

		// Automatically snooze the alarm
		autoSnoozeHandler.postDelayed({
			NacLog.i("Auto snoozing the active alarm service")
			snooze()
		}, delay)
	}

	companion object
	{

		/**
		 * Action to start the service.
		 */
		const val ACTION_START_SERVICE = "com.nfcalarmclock.ACTION_START_SERVICE"

		/**
		 * Action to stop the service.
		 */
		const val ACTION_STOP_SERVICE = "com.nfcalarmclock.ACTION_STOP_SERVICE"

		/**
		 * Action to skip the service.
		 */
		const val ACTION_SKIP_SERVICE = "com.nfcalarmclock.ACTION_SKIP_SERVICE"

		/**
		 * Action to dismiss the alarm.
		 */
		const val ACTION_DISMISS_ALARM = "com.nfcalarmclock.ACTION_DISMISS_ALARM"

		/**
		 * Action to dismiss the alarm with NFC.
		 */
		const val ACTION_DISMISS_ALARM_WITH_NFC = "com.nfcalarmclock.ACTION_DISMISS_ALARM_WITH_NFC"

		/**
		 * Action to snooze the alarm.
		 */
		const val ACTION_SNOOZE_ALARM = "com.nfcalarmclock.ACTION_SNOOZE_ALARM"

		/**
		 * Action to do when alarms are equal. This is to say when the service
		 * is started with the same alarm.
		 */
		private const val ACTION_EQUAL_ALARMS = "com.nfcalarmclock.ACTION_EQUAL_ALARMS"

		/**
		 * Tag for the wakelock.
		 */
		const val WAKELOCK_TAG = "NFC Alarm Clock:NacActiveAlarmService"

		/**
		 * Dismiss the service for the given alarm.
		 */
		fun dismissAlarmService(context: Context, alarm: NacAlarm?)
		{
			// TODO: If there are crashes due to foreground, maybe this is causing it?
			// Create an intent with the alarm service
			val intent = getDismissIntent(context, alarm)

			// Start the service. This will not be a foreground service so do
			// not need to call startForegroundService()
			context.startService(intent)
		}

		/**
		 * Get an intent that will be used to dismiss the foreground alarm
		 * service.
		 *
		 * @return An intent that will be used to dismiss the foreground alarm
		 *         service.
		 */
		fun getDismissIntent(context: Context, alarm: NacAlarm?): Intent
		{
			// Create the intent with the alarm service
			return Intent(ACTION_DISMISS_ALARM, null, context, NacActiveAlarmService::class.java)
				.addAlarm(alarm)
		}

		/**
		 * Create an intent that will be used to skip the alarm service.
		 *
		 * @param context A context.
		 * @param alarm   An alarm.
		 *
		 * @return The service intent.
		 */
		fun getSkipIntent(context: Context, alarm: NacAlarm?): Intent
		{
			// Create an intent with the alarm service
			return Intent(ACTION_SKIP_SERVICE, null, context, NacActiveAlarmService::class.java)
				.addAlarm(alarm)
		}

		/**
		 * Get an intent that will be used to snooze the foreground alarm
		 * service.
		 *
		 * @return An intent that will be used to snooze the foreground alarm
		 *         service.
		 */
		fun getSnoozeIntent(context: Context?, alarm: NacAlarm?): Intent
		{
			// Create the intent with the alarm service
			return Intent(ACTION_SNOOZE_ALARM, null, context, NacActiveAlarmService::class.java)
				.addAlarm(alarm)
		}

		/**
		 * Create an intent that will be used to start the foreground alarm
		 * service.
		 *
		 * @param context A context.
		 * @param alarm   An alarm.
		 *
		 * @return The Foreground service intent.
		 */
		fun getStartIntent(context: Context, alarm: NacAlarm?): Intent
		{
			// Create an intent with the alarm service
			return Intent(ACTION_START_SERVICE, null, context, NacActiveAlarmService::class.java)
				.addAlarm(alarm)
		}

		/**
		 * Snooze the alarm service for the given alarm.
		 */
		fun snoozeAlarmService(context: Context, alarm: NacAlarm?)
		{
			// Create an intent with the alarm activity
			val intent = getSnoozeIntent(context, alarm)

			// Start the service. This will not be a foreground service so do
			// not need to call startForegroundService()
			context.startService(intent)
		}

		/**
		 * Start the foreground service.
		 */
		fun startAlarmService(context: Context, alarm: NacAlarm?)
		{
			// Create the intent
			val intent = getStartIntent(context, alarm)

			// Check if the API >= 26
			//
			// Note: Skipped alarms will use the normal startService() since they will stop the
			// service immediately and won't need to be in the foreground
			if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) && (alarm?.shouldSkipNextAlarm != true))
			{
				// Start the foreground service
				context.startForegroundService(intent)
			}
			// API is < 26
			else
			{
				// Start the service
				context.startService(intent)
			}
		}

	}

}