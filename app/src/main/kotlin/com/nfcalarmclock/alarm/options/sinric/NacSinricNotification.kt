package com.nfcalarmclock.alarm.options.sinric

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
 * Notification of the Sinric Pro trigger of an alarm: shown while it runs, or when
 * it failed.
 *
 * @param context Context.
 * @param alarm Alarm.
 * @param error Why it failed. Null while it runs.
 */
class NacSinricNotification(
	context: Context,
	private val alarm: NacAlarm,
	private val error: String? = null
) : NacBaseNotificationBuilder(context, "NacNotiChannelSinric")
{

	/**
	 * @see NacBaseNotificationBuilder.id
	 *
	 * One ID while running, since the service only has one foreground
	 * notification. A failure has one per alarm.
	 */
	override val id: Int
		get() = if (error == null) BASE_ID else BASE_ID + alarm.id.toInt()

	/**
	 * @see NacBaseNotificationBuilder.channelName
	 */
	override val channelName: String = context.getString(R.string.title_sinric)

	/**
	 * @see NacBaseNotificationBuilder.channelDescription
	 */
	override val channelDescription: String = context.getString(R.string.description_sinric_channel)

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
	override val group: String = "NacNotiGroupSinric"

	/**
	 * @see NacBaseNotificationBuilder.contentText
	 */
	override val contentText: String
		get() = if (error != null)
		{
			"$error ${context.getString(R.string.message_logs_tap_for_details)}"
		}
		else
		{
			context.getString(R.string.message_sinric_running)
		}

	/**
	 * @see NacBaseNotificationBuilder.contentPendingIntent
	 */
	override val contentPendingIntent: PendingIntent
		get() = if (error != null) NacMainActivity.getShowLogsPendingIntent(context)
			else NacMainActivity.getStartPendingIntent(context)

	/**
	 * Constructor.
	 */
	init
	{
		// Create the channel
		setupChannel()

		// Get the title
		val titleId = if (error != null) R.string.message_sinric_failed else R.string.title_sinric
		val title = "<b>${context.getString(titleId)}</b>"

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
			.setOngoing(error == null)
			.setShowWhen(true)

		// Failure: show the whole reason when expanded
		if (error != null)
		{
			this.setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
		}
	}

	companion object
	{

		/**
		 * The base ID value to use for this type of notification.
		 */
		const val BASE_ID: Int = 5000

	}

}
