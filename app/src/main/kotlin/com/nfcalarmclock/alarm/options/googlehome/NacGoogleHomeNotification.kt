package com.nfcalarmclock.alarm.options.googlehome

import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.nfcalarmclock.R
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.main.NacMainActivity
import com.nfcalarmclock.view.notification.NacBaseNotificationBuilder
import com.nfcalarmclock.view.toSpannedString

/**
 * Notification of the Google Home actions of an alarm: shown while they run, or
 * with their result.
 *
 * @param context Context.
 * @param alarm Alarm.
 * @param atAlarm Whether the actions run when the alarm goes off, instead of
 *   before it.
 * @param result Lines of the result, e.g. "Heater: On". Null while the actions run.
 * @param hasFailed Whether an action of the result failed.
 */
class NacGoogleHomeNotification(
	context: Context,
	private val alarm: NacAlarm,
	private val atAlarm: Boolean = false,
	private val result: List<String>? = null,
	private val hasFailed: Boolean = false
) : NacBaseNotificationBuilder(context, "NacNotiChannelGoogleHome")
{

	/**
	 * @see NacBaseNotificationBuilder.id
	 *
	 * One ID while running, since the service only has one foreground
	 * notification. The results of before and at the alarm are kept apart.
	 */
	override val id: Int
		get() = when
		{
			result == null -> BASE_ID
			atAlarm -> AT_ALARM_BASE_ID + alarm.id.toInt()
			else -> BASE_ID + alarm.id.toInt()
		}

	/**
	 * @see NacBaseNotificationBuilder.channelName
	 */
	override val channelName: String = context.getString(R.string.title_google_home)

	/**
	 * @see NacBaseNotificationBuilder.channelDescription
	 */
	override val channelDescription: String = context.getString(R.string.description_google_home_channel)

	/**
	 * @see NacBaseNotificationBuilder.channelImportance
	 */
	override val channelImportance: Int = NotificationManagerCompat.IMPORTANCE_LOW

	/**
	 * @see NacBaseNotificationBuilder.priorityLevel
	 */
	override val priorityLevel: Int = NotificationCompat.PRIORITY_LOW

	/**
	 * @see NacBaseNotificationBuilder.category
	 */
	override val category: String = NotificationCompat.CATEGORY_SERVICE

	/**
	 * @see NacBaseNotificationBuilder.group
	 */
	override val group: String = "NacNotiGroupGoogleHome"

	/**
	 * @see NacBaseNotificationBuilder.contentText
	 */
	override val contentText: String
		get() = when
		{
			result != null -> result.joinToString(" · ")
			atAlarm -> context.getString(R.string.title_google_home_at_alarm)
			else -> context.getString(R.string.message_google_home_running)
		}

	/**
	 * @see NacBaseNotificationBuilder.contentPendingIntent
	 */
	override val contentPendingIntent: PendingIntent
		get() = if (result != null) NacMainActivity.getShowLogsPendingIntent(context)
			else NacMainActivity.getStartPendingIntent(context)

	/**
	 * Constructor.
	 */
	init
	{
		// Create the channel
		setupChannel()

		// Get the title
		val title = "<b>${context.getString(R.string.title_google_home)}</b>"

		// Build the notification
		this.setPriority(priorityLevel)
			.setCategory(category)
			.setGroup(group)
			.setContentTitle(title.toSpannedString())
			.setContentText(contentText)
			.setContentIntent(contentPendingIntent)
			.setSmallIcon(smallIcon)
			.setTicker(channelName)
			.setColor(ContextCompat.getColor(context, R.color.ic_launcher_background))
			.setAutoCancel(true)
			.setOngoing(result == null)
			.setShowWhen(true)

		// Result: say when it ran, and show one device per line when expanded
		if (result != null)
		{
			val whenId = if (atAlarm) R.string.title_google_home_at_alarm else R.string.title_google_home_before_alarm

			val details = if (hasFailed) listOf(context.getString(R.string.message_logs_tap_for_details)) else emptyList()

			this.setSubText(context.getString(whenId))
				.setStyle(NotificationCompat.BigTextStyle().bigText((result + details).joinToString("\n")))
		}
	}

	companion object
	{

		/**
		 * The base ID value to use for this type of notification.
		 */
		const val BASE_ID: Int = 5000

		/**
		 * The base ID of the result of the actions that run when the alarm goes off.
		 */
		const val AT_ALARM_BASE_ID: Int = 105000

	}

}
