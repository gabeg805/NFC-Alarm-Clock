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
 * Notification shown while Google Home actions run before an alarm, or when they failed.
 *
 * @param context Context.
 * @param alarm Alarm.
 * @param failed Whether the actions failed.
 */
class NacGoogleHomeNotification(
	context: Context,
	private val alarm: NacAlarm,
	private val failed: Boolean = false
) : NacBaseNotificationBuilder(context, "NacNotiChannelGoogleHome")
{

	/**
	 * @see NacBaseNotificationBuilder.id
	 */
	override val id: Int
		get() = BASE_ID + alarm.id.toInt()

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
		get() = if (failed)
		{
			context.getString(R.string.message_google_home_failed)
		}
		else
		{
			context.getString(R.string.message_google_home_running)
		}

	/**
	 * @see NacBaseNotificationBuilder.contentPendingIntent
	 */
	override val contentPendingIntent: PendingIntent
		get() = NacMainActivity.getStartPendingIntent(context)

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
			.setOngoing(!failed)
			.setShowWhen(true)
	}

	companion object
	{

		/**
		 * The base ID value to use for this type of notification.
		 */
		const val BASE_ID: Int = 5000

	}

}
