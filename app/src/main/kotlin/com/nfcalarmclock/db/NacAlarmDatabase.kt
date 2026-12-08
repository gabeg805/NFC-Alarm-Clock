package com.nfcalarmclock.db

import android.annotation.SuppressLint
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.net.Uri
import androidx.core.net.toUri
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.DeleteColumn
import androidx.room.RenameColumn
import androidx.room.Room.databaseBuilder
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.alarm.db.NacAlarmDao
import com.nfcalarmclock.alarm.db.NacAlarmTypeConverters
import com.nfcalarmclock.db.NacAlarmDatabase.AddAutoDismissAndSnoozeSettingsToAllAlarmsMigration
import com.nfcalarmclock.db.NacAlarmDatabase.ChangeFlashlightOnOffDurationTypeToStringMigration
import com.nfcalarmclock.db.NacAlarmDatabase.ClearAllStatisticsMigration
import com.nfcalarmclock.db.NacAlarmDatabase.ClearNfcTagTableMigration
import com.nfcalarmclock.db.NacAlarmDatabase.ConvertDismissAndSnoozeOptionsFromMinutesToSecondsMigration
import com.nfcalarmclock.db.NacAlarmDatabase.DropNfcTagTableMigration
import com.nfcalarmclock.db.NacAlarmDatabase.FixDismissAndSnoozeOptionsConvertedFromMinutesToSecondsMigration
import com.nfcalarmclock.db.NacAlarmDatabase.FixFlashlightBlinkEmptyStringDurationMigration
import com.nfcalarmclock.db.NacAlarmDatabase.RemoveGoogleHomeAddSinricMigration
import com.nfcalarmclock.db.NacAlarmDatabase.RemoveSnoozeHourMinuteColumnsAndRenameShouldEasySnoozeColumnMigration
import com.nfcalarmclock.db.NacAlarmDatabase.RemoveUseTtsColumnMigration
import com.nfcalarmclock.db.NacAlarmDatabase.RenameShouldDeleteAlarmAfterDismissedColumnMigration
import com.nfcalarmclock.db.NacAlarmDatabase.UpdateRepeatFrequencyFrom0To1Migration
import com.nfcalarmclock.db.NacAlarmDatabase.UpdateRepeatFrequencyUnitFrom0To1Migration
import com.nfcalarmclock.db.NacOldDatabase.Companion.read
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.nfc.db.NacNfcTag
import com.nfcalarmclock.nfc.db.NacNfcTagDao
import com.nfcalarmclock.shared.NacSharedPreferences
import com.nfcalarmclock.statistics.db.NacAlarmCreatedStatistic
import com.nfcalarmclock.statistics.db.NacAlarmCreatedStatisticDao
import com.nfcalarmclock.statistics.db.NacAlarmDeletedStatistic
import com.nfcalarmclock.statistics.db.NacAlarmDeletedStatisticDao
import com.nfcalarmclock.statistics.db.NacAlarmDismissedStatistic
import com.nfcalarmclock.statistics.db.NacAlarmDismissedStatisticDao
import com.nfcalarmclock.statistics.db.NacAlarmMissedStatistic
import com.nfcalarmclock.statistics.db.NacAlarmMissedStatisticDao
import com.nfcalarmclock.statistics.db.NacAlarmSnoozedStatistic
import com.nfcalarmclock.statistics.db.NacAlarmSnoozedStatisticDao
import com.nfcalarmclock.statistics.db.NacStatisticTypeConverters
import com.nfcalarmclock.system.file.NacFileTree
import com.nfcalarmclock.system.getDeviceProtectedStorageContext
import com.nfcalarmclock.system.media.NacMedia
import com.nfcalarmclock.system.media.buildLocalMediaPath
import com.nfcalarmclock.system.media.getMediaArtist
import com.nfcalarmclock.system.media.getMediaTitle
import com.nfcalarmclock.system.scheduler.NacScheduler
import com.nfcalarmclock.timer.db.NacTimer
import com.nfcalarmclock.timer.db.NacTimerDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.util.TreeMap
import javax.inject.Singleton

/**
 * Update the media attributes when copying from another database.
 *
 * @return 0 if the media exists on this device and 1 if the media does not exist and
 *         the attributes needed to be cleared.
 */
fun NacAlarm.updateMediaFromDb(
	deviceContext: Context,
	allMediaFiles: List<Uri>,
	allRingtones: TreeMap<String, String>
): Int
{
	// Get the media uri
	val uri = mediaPath.toUri()

	// No media, so do nothing
	if (mediaPath.isEmpty())
	{
		return 0
	}
	// Directory media type
	else if (mediaType == NacMedia.TYPE_DIRECTORY)
	{
		val dir = File(mediaPath)

		// Directory exists and is in fact a directory
		if (dir.exists() && dir.isDirectory)
		{
			return 0
		}
	}
	// Media file exists
	else if (allMediaFiles.contains(uri))
	{
		mediaArtist = uri.getMediaArtist(deviceContext)
		mediaTitle = uri.getMediaTitle(deviceContext)
		mediaType = NacMedia.TYPE_FILE
		localMediaPath = buildLocalMediaPath(deviceContext, mediaArtist, mediaTitle, mediaType)

		return 0
	}
	// Ringtone exists
	else if (allRingtones.values.contains(mediaPath))
	{
		mediaArtist = uri.getMediaArtist(deviceContext)
		mediaTitle = uri.getMediaTitle(deviceContext)
		mediaType = NacMedia.TYPE_RINGTONE
		localMediaPath = buildLocalMediaPath(deviceContext, mediaArtist, mediaTitle, mediaType)

		return 0
	}

	// Log for alarm vs timer
	if (this is NacTimer)
	{
		NacLog.w("Clearing media : Duration=${duration} | Name=${nameNormalized} | Media type=${mediaType} | Media path=${mediaPath}")
	}
	else
	{
		NacLog.w("Clearing media : Time=${"%02d".format(hour)}:${"%02d".format(minute)} | Days=${days} | Name=${nameNormalized} | Media type=${mediaType} | Media path=${mediaPath}")
	}

	// Clear media
	mediaPath = ""
	mediaTitle = ""
	mediaArtist = ""
	mediaType = 0
	localMediaPath = ""

	return 1
}

/**
 * Store alarms in a Room database.
 */
@Database(version = 53,
	entities = [
		NacAlarm::class,
		NacAlarmCreatedStatistic::class,
		NacAlarmDeletedStatistic::class,
		NacAlarmDismissedStatistic::class,
		NacAlarmMissedStatistic::class,
		NacAlarmSnoozedStatistic::class,
		NacNfcTag::class,
		NacTimer::class],
	autoMigrations = [
		AutoMigration(from = 1,  to = 2),
		AutoMigration(from = 2,  to = 3, spec = ClearAllStatisticsMigration::class),
		AutoMigration(from = 3,  to = 4),
		AutoMigration(from = 4,  to = 5),
		AutoMigration(from = 5,  to = 6),
		AutoMigration(from = 6,  to = 7),
		AutoMigration(from = 7,  to = 8),
		AutoMigration(from = 8,  to = 9),
		AutoMigration(from = 9,  to = 10),
		AutoMigration(from = 10, to = 11, spec = RemoveUseTtsColumnMigration::class),
		AutoMigration(from = 11, to = 12),
		AutoMigration(from = 12, to = 13),
		AutoMigration(from = 13, to = 14),
		AutoMigration(from = 14, to = 15),
		AutoMigration(from = 15, to = 16),
		AutoMigration(from = 16, to = 17, spec = ClearNfcTagTableMigration::class),
		AutoMigration(from = 17, to = 18, spec = DropNfcTagTableMigration::class),
		AutoMigration(from = 18, to = 19, spec = ClearNfcTagTableMigration::class),
		AutoMigration(from = 19, to = 20, spec = AddAutoDismissAndSnoozeSettingsToAllAlarmsMigration::class),
		AutoMigration(from = 20, to = 21),
		AutoMigration(from = 21, to = 22, spec = ChangeFlashlightOnOffDurationTypeToStringMigration::class),
		AutoMigration(from = 22, to = 23),
		AutoMigration(from = 23, to = 24),
		AutoMigration(from = 24, to = 25),
		AutoMigration(from = 25, to = 26),
		AutoMigration(from = 26, to = 27),
		AutoMigration(from = 27, to = 28),
		AutoMigration(from = 28, to = 29, spec = ConvertDismissAndSnoozeOptionsFromMinutesToSecondsMigration::class),
		AutoMigration(from = 29, to = 30, spec = FixDismissAndSnoozeOptionsConvertedFromMinutesToSecondsMigration::class),
		AutoMigration(from = 30, to = 31),
		AutoMigration(from = 31, to = 32),
		AutoMigration(from = 32, to = 33),
		AutoMigration(from = 33, to = 34),
		AutoMigration(from = 34, to = 35),
		AutoMigration(from = 35, to = 36),
		AutoMigration(from = 36, to = 37),
		AutoMigration(from = 37, to = 38, spec = UpdateRepeatFrequencyFrom0To1Migration::class),
		AutoMigration(from = 38, to = 39),
		AutoMigration(from = 39, to = 40, spec = UpdateRepeatFrequencyUnitFrom0To1Migration::class),
		AutoMigration(from = 40, to = 41, spec = RemoveSnoozeHourMinuteColumnsAndRenameShouldEasySnoozeColumnMigration::class),
		AutoMigration(from = 41, to = 42, spec = RenameShouldDeleteAlarmAfterDismissedColumnMigration::class),
		AutoMigration(from = 42, to = 43),
		AutoMigration(from = 43, to = 44),
		AutoMigration(from = 44, to = 45, spec = FixFlashlightBlinkEmptyStringDurationMigration::class),
		AutoMigration(from = 45, to = 46),
		AutoMigration(from = 46, to = 47),
		AutoMigration(from = 47, to = 48),
		AutoMigration(from = 48, to = 49),
		AutoMigration(from = 49, to = 50),
		AutoMigration(from = 50, to = 51),
		AutoMigration(from = 51, to = 52),
		AutoMigration(from = 52, to = 53, spec = RemoveGoogleHomeAddSinricMigration::class),
	]
)
@TypeConverters(NacAlarmTypeConverters::class, NacStatisticTypeConverters::class)
abstract class NacAlarmDatabase
	: RoomDatabase()
{

	/**
	 * Store alarms in the database.
	 */
	abstract fun alarmDao(): NacAlarmDao

	/**
	 * Store created alarm statistics in the database.
	 */
	abstract fun alarmCreatedStatisticDao(): NacAlarmCreatedStatisticDao

	/**
	 * Store deleted alarm statistics in the database.
	 */
	abstract fun alarmDeletedStatisticDao(): NacAlarmDeletedStatisticDao

	/**
	 * Store dismissed alarm statistics in the database.
	 */
	abstract fun alarmDismissedStatisticDao(): NacAlarmDismissedStatisticDao

	/**
	 * Store missed alarm statistics in the database.
	 */
	abstract fun alarmMissedStatisticDao(): NacAlarmMissedStatisticDao

	/**
	 * Store snoozed alarm statistics in the database.
	 */
	abstract fun alarmSnoozedStatisticDao(): NacAlarmSnoozedStatisticDao

	/**
	 * Store NFC tags in the database.
	 */
	abstract fun nfcTagDao(): NacNfcTagDao

	/**
	 * Store timers in the database.
	 */
	abstract fun timerDao(): NacTimerDao

	/**
	 * Added default snooze and auto dismiss settings to all alarms, since they will now
	 * be able to be changed on a per alarm basis.
	 */
	internal class AddAutoDismissAndSnoozeSettingsToAllAlarmsMigration : AutoMigrationSpec
	{
		override fun onPostMigrate(db: SupportSQLiteDatabase)
		{
			// Get default auto dismiss and snooze values
			val autoDismissTime = sharedPreferences?.oldAutoDismissTime ?: 15
			val snoozeDuration = sharedPreferences?.oldSnoozeDurationValue ?: 5
			val maxSnoozes = sharedPreferences?.oldMaxSnoozeValue ?: -1
			val easySnooze = if (sharedPreferences?.shouldEasySnooze == true) 1 else 0

			// Add default values to all alarms
			db.execSQL("UPDATE alarm SET auto_dismiss_time=$autoDismissTime")
			db.execSQL("UPDATE alarm SET snooze_duration=$snoozeDuration")
			db.execSQL("UPDATE alarm SET max_snooze=$maxSnoozes")
			db.execSQL("UPDATE alarm SET should_use_easy_snooze=$easySnooze")
		}
	}

	/**
	 * Change the type of the flashlight on/off duration from Int to String.
	 */
	internal class ChangeFlashlightOnOffDurationTypeToStringMigration : AutoMigrationSpec
	{
		override fun onPostMigrate(db: SupportSQLiteDatabase)
		{
			// Create new table
			db.execSQL("CREATE TABLE IF NOT EXISTS alarm_new (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `is_active` INTEGER NOT NULL, `time_active` INTEGER NOT NULL, `snooze_count` INTEGER NOT NULL, `is_enabled` INTEGER NOT NULL, `hour` INTEGER NOT NULL, `minute` INTEGER NOT NULL, `snooze_hour` INTEGER NOT NULL, `snooze_minute` INTEGER NOT NULL, `days` INTEGER NOT NULL, `should_repeat` INTEGER NOT NULL, `should_vibrate` INTEGER NOT NULL, `should_use_nfc` INTEGER NOT NULL, `should_use_flashlight` INTEGER NOT NULL DEFAULT 0, `flashlight_strength_level` INTEGER NOT NULL DEFAULT 0, `flashlight_on_duration` TEXT NOT NULL DEFAULT '0', `flashlight_off_duration` TEXT NOT NULL DEFAULT '0', `nfc_tag_id` TEXT NOT NULL, `media_path` TEXT NOT NULL, `media_title` TEXT NOT NULL, `media_type` INTEGER NOT NULL, `should_shuffle_media` INTEGER NOT NULL DEFAULT 0, `should_recursively_play_media` INTEGER NOT NULL DEFAULT 0, `volume` INTEGER NOT NULL, `audio_source` TEXT NOT NULL, `name` TEXT NOT NULL, `should_say_current_time` INTEGER NOT NULL DEFAULT 0, `should_say_alarm_name` INTEGER NOT NULL DEFAULT 0, `tts_frequency` INTEGER NOT NULL, `should_gradually_increase_volume` INTEGER NOT NULL, `gradually_increase_volume_wait_time` INTEGER NOT NULL DEFAULT 5, `should_restrict_volume` INTEGER NOT NULL, `auto_dismiss_time` INTEGER NOT NULL DEFAULT 0, `should_dismiss_early` INTEGER NOT NULL, `dismiss_early_time` INTEGER NOT NULL, `time_of_dismiss_early_alarm` INTEGER NOT NULL, `snooze_duration` INTEGER NOT NULL DEFAULT 0, `max_snooze` INTEGER NOT NULL DEFAULT 0, `should_use_easy_snooze` INTEGER NOT NULL DEFAULT 0, `should_show_reminder` INTEGER NOT NULL DEFAULT 0, `time_to_show_reminder` INTEGER NOT NULL DEFAULT 5, `reminder_frequency` INTEGER NOT NULL DEFAULT 0, `should_use_tts_for_reminder` INTEGER NOT NULL DEFAULT 0)")

			// Copy the data
			db.execSQL("INSERT INTO alarm_new (id, is_active, time_active, snooze_count, is_enabled, hour, minute, snooze_hour, snooze_minute, days, should_repeat, should_vibrate, should_use_nfc, should_use_flashlight, flashlight_strength_level, flashlight_on_duration, flashlight_off_duration, nfc_tag_id, media_path, media_title, media_type, should_shuffle_media, should_recursively_play_media, volume, audio_source, name, should_say_current_time, should_say_alarm_name, tts_frequency, should_gradually_increase_volume, gradually_increase_volume_wait_time, should_restrict_volume, auto_dismiss_time, should_dismiss_early, dismiss_early_time, time_of_dismiss_early_alarm, snooze_duration, max_snooze, should_use_easy_snooze, should_show_reminder, time_to_show_reminder, reminder_frequency, should_use_tts_for_reminder) SELECT id, is_active, time_active, snooze_count, is_enabled, hour, minute, snooze_hour, snooze_minute, days, should_repeat, should_vibrate, should_use_nfc, should_use_flashlight, flashlight_strength_level, flashlight_on_duration, flashlight_off_duration, nfc_tag_id, media_path, media_title, media_type, should_shuffle_media, should_recursively_play_media, volume, audio_source, name, should_say_current_time, should_say_alarm_name, tts_frequency, should_gradually_increase_volume, gradually_increase_volume_wait_time, should_restrict_volume, auto_dismiss_time, should_dismiss_early, dismiss_early_time, time_of_dismiss_early_alarm, snooze_duration, max_snooze, should_use_easy_snooze, should_show_reminder, time_to_show_reminder, reminder_frequency, should_use_tts_for_reminder FROM alarm")

			// Drop the old table
			db.execSQL("DROP TABLE alarm")

			// Rename the new table to the old name
			db.execSQL("ALTER TABLE alarm_new RENAME TO alarm")
		}
	}

	/**
	 * Clear all statistics when auto-migrating.
	 */
	internal class ClearAllStatisticsMigration : AutoMigrationSpec
	{
		override fun onPostMigrate(db: SupportSQLiteDatabase)
		{
			// Set that stats should be started
			sharedPreferences?.appStartStatistics = true

			// Clear all stats
			db.execSQL("DROP TABLE alarm_created_statistic")
			db.execSQL("DROP TABLE alarm_deleted_statistic")
			db.execSQL("DROP TABLE alarm_dismissed_statistic")
			db.execSQL("DROP TABLE alarm_missed_statistic")
			db.execSQL("DROP TABLE alarm_snoozed_statistic")
			db.execSQL("CREATE TABLE IF NOT EXISTS alarm_created_statistic (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestamp INTEGER NOT NULL)")
			db.execSQL("CREATE TABLE IF NOT EXISTS alarm_deleted_statistic (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestamp INTEGER NOT NULL, hour INTEGER NOT NULL, minute INTEGER NOT NULL, name TEXT DEFAULT '')")
			db.execSQL("CREATE TABLE IF NOT EXISTS alarm_dismissed_statistic (used_nfc INTEGER NOT NULL, id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestamp INTEGER NOT NULL, alarm_id INTEGER, hour INTEGER NOT NULL, minute INTEGER NOT NULL, name TEXT DEFAULT '', FOREIGN KEY(alarm_id) REFERENCES alarm(id) ON UPDATE NO ACTION ON DELETE SET NULL )")
			db.execSQL("CREATE TABLE IF NOT EXISTS alarm_missed_statistic (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestamp INTEGER NOT NULL, alarm_id INTEGER, hour INTEGER NOT NULL, minute INTEGER NOT NULL, name TEXT DEFAULT '', FOREIGN KEY(alarm_id) REFERENCES alarm(id) ON UPDATE NO ACTION ON DELETE SET NULL )")
			db.execSQL("CREATE TABLE IF NOT EXISTS alarm_snoozed_statistic (duration INTEGER NOT NULL DEFAULT 0, id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestamp INTEGER NOT NULL, alarm_id INTEGER, hour INTEGER NOT NULL, minute INTEGER NOT NULL, name TEXT DEFAULT '', FOREIGN KEY(alarm_id) REFERENCES alarm(id) ON UPDATE NO ACTION ON DELETE SET NULL )")
		}
	}

	/**
	 * Delete everything in the NFC tag table if it exists when auto-migrating.
	 */
	internal class ClearNfcTagTableMigration: AutoMigrationSpec
	{
		override fun onPostMigrate(db: SupportSQLiteDatabase)
		{
			db.execSQL("DELETE FROM nfc_tag")
		}
	}

	/**
	 * Drop the NFC tag table if it exists when auto-migrating.
	 */
	internal class DropNfcTagTableMigration: AutoMigrationSpec
	{
		override fun onPostMigrate(db: SupportSQLiteDatabase)
		{
			db.execSQL("DROP TABLE IF EXISTS nfc_tag")
			db.execSQL("CREATE TABLE IF NOT EXISTS `nfc_tag` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `nfc_id` TEXT NOT NULL)")
			db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_nfc_tag_nfc_id` ON `nfc_tag` (`nfc_id`)")
		}
	}

	/**
	 * Convert dismiss and snooze options from using units of minutes to seconds.
	 *
	 * The following columns are affected:
	 *
	 *     - Auto dismiss
	 *     - Auto snooze
	 *     - Snooze duration
	 */
	internal class ConvertDismissAndSnoozeOptionsFromMinutesToSecondsMigration : AutoMigrationSpec
	{
		override fun onPostMigrate(db: SupportSQLiteDatabase)
		{
			// Convert shared preference values from minutes to seconds
			//
			// Note: A check is done before hand to make sure they have not been
			//       converted yet and/or to make sure the default value (which is in
			//       seconds) is not being returned
			sharedPreferences?.let {
				if (it.autoDismissTime < 100)
				{
					it.autoDismissTime *= 60
				}
			}

			sharedPreferences?.let {
				if (it.autoSnoozeTime < 100)
				{
					it.autoSnoozeTime *= 60
				}
			}

			sharedPreferences?.let {
				if (it.snoozeDuration < 100)
				{
					it.snoozeDuration *= 60
				}
			}

			// Convert database values from minutes to seconds
			db.execSQL("UPDATE alarm SET auto_dismiss_time=auto_dismiss_time*60")
			db.execSQL("UPDATE alarm SET auto_snooze_time=auto_snooze_time*60")
			db.execSQL("UPDATE alarm SET snooze_duration=snooze_duration*60")
		}
	}

	/**
	 * Fix dismiss and snooze options when converted from units of minutes to seconds.
	 *
	 * The following columns are affected:
	 *
	 *     - Auto dismiss
	 *     - Auto snooze
	 *     - Snooze duration
	 */
	internal class FixDismissAndSnoozeOptionsConvertedFromMinutesToSecondsMigration : AutoMigrationSpec
	{
		override fun onPostMigrate(db: SupportSQLiteDatabase)
		{
			// Fix the shared preference values that were converted from minutes to seconds
			//
			// Note: A check is done before hand to make sure they were converted
			//       incorrectly, in which case the fix will take place.
			sharedPreferences?.let {
				if (it.autoDismissTime > 3700)
				{
					it.autoDismissTime /= 60
				}
			}

			sharedPreferences?.let {
				if (it.autoSnoozeTime > 1900)
				{
					it.autoSnoozeTime /= 60
				}
			}

			sharedPreferences?.let {
				if (it.snoozeDuration > 5500)
				{
					it.snoozeDuration /= 60
				}
			}
		}
	}

	/**
	 * Fix the case where the flashlight should blink, but the duration times are empty
	 * strings.
	 */
	internal class FixFlashlightBlinkEmptyStringDurationMigration : AutoMigrationSpec
	{
		override fun onPostMigrate(db: SupportSQLiteDatabase)
		{
			db.execSQL("UPDATE alarm SET flashlight_on_duration='1.0' WHERE should_blink_flashlight=1 AND flashlight_on_duration=''")
			db.execSQL("UPDATE alarm SET flashlight_off_duration='1.0' WHERE should_blink_flashlight=1 AND flashlight_off_duration=''")
		}
	}

	/**
	 * Rename the "should delete alarm after dismissed" column so that it does not
	 * include the word "alarm" and can be used for a timer as well.
	 */
	@RenameColumn(tableName =  "alarm", fromColumnName = "should_delete_alarm_after_dismissed", toColumnName = "should_delete_after_dismissed")
	@RenameColumn(tableName =  "alarm", fromColumnName = "should_dismiss_early", toColumnName = "can_dismiss_early")
	@RenameColumn(tableName =  "alarm", fromColumnName = "should_say_alarm_name", toColumnName = "should_say_name")
	internal class RenameShouldDeleteAlarmAfterDismissedColumnMigration : AutoMigrationSpec

	/**
	 * Replace Google Home with Sinric Pro. Sinric Pro starts off for every alarm, and
	 * the minutes before the alarm are kept.
	 */
	@DeleteColumn(tableName = "alarm", columnName = "should_use_google_home")
	@DeleteColumn(tableName = "alarm", columnName = "google_home_actions")
	@RenameColumn(tableName = "alarm", fromColumnName = "time_to_run_google_home", toColumnName = "time_to_run_sinric")
	internal class RemoveGoogleHomeAddSinricMigration : AutoMigrationSpec

	/**
	 * Remove the "Use TTS" column when auto-migrating.
	 */
	@DeleteColumn(tableName = "alarm", columnName = "should_use_tts")
	internal class RemoveUseTtsColumnMigration : AutoMigrationSpec

	/**
	 * Remove the snooze hour and minute columns and rename the "should easy snooze"
	 * column when auto-migrating.
	 */
	@RenameColumn(tableName =  "alarm", fromColumnName = "should_use_easy_snooze", toColumnName = "should_easy_snooze")
	@DeleteColumn(tableName = "alarm", columnName = "snooze_hour")
	@DeleteColumn(tableName = "alarm", columnName = "snooze_minute")
	internal class RemoveSnoozeHourMinuteColumnsAndRenameShouldEasySnoozeColumnMigration : AutoMigrationSpec

	/**
	 * Update all values of the repeat frequency from 0 (the old default value) to 1
	 * (the new default value).
	 */
	internal class UpdateRepeatFrequencyFrom0To1Migration : AutoMigrationSpec
	{
		override fun onPostMigrate(db: SupportSQLiteDatabase)
		{
			// Update the table
			db.execSQL("UPDATE alarm SET repeat_frequency=1 WHERE repeat_frequency=0")

			// Update the shared preferences
			sharedPreferences?.repeatFrequency = 1
		}
	}

	/**
	 * Update all values of the repeat frequency unit from 0 to 4.
	 */
	internal class UpdateRepeatFrequencyUnitFrom0To1Migration : AutoMigrationSpec
	{
		override fun onPostMigrate(db: SupportSQLiteDatabase)
		{
			// Update the table
			db.execSQL("UPDATE alarm SET repeat_frequency_units=4 WHERE repeat_frequency_units=0")
		}
	}

	/**
	 * Static stuff.
	 */
	companion object
	{

		/**
		 * Name of the database.
		 */
		private const val DB_NAME = "NfcAlarmClock.db"

		/**
		 * Singleton instance of the database.
		 */
		@SuppressLint("StaticFieldLeak")
		@Volatile
		private var INSTANCE: NacAlarmDatabase? = null

		/**
		 * Application context.
		 *
		 * This will only be used when the Room database is created, in order to
		 * migrate from the old SQLite database to the Room database. Otherwise, this
		 * will be null.
		 */
		@SuppressLint("StaticFieldLeak")
		private var context: Context? = null

		/**
		 * Shared preferences that is only used during auto migration
		 */
		private var sharedPreferences: NacSharedPreferences? = null

		/**
		 * Callback for populating the database, for testing purposes.
		 */
		private val sDatabaseCallback: Callback = object : Callback()
		{

			/**
			 * Called when the database is created
			 */
			override fun onCreate(db: SupportSQLiteDatabase)
			{
				// Super
				super.onCreate(db)

				// Check if the old database exists
				if (NacOldDatabase.exists(context!!))
				{
					val coroutineScope = CoroutineScope(Dispatchers.IO)

					// Start process to delete the old database
					cancelOldAlarms(context!!)
					migrateOldDatabase(context!!, coroutineScope)
					deleteOldDatabase(context!!)

					// Cancel the coroutine scope
					coroutineScope.cancel()
				}
			}

			/**
			 * Called when the database is opened
			 */
			override fun onOpen(db: SupportSQLiteDatabase)
			{
				// Super
				super.onOpen(db)

				// Done with context and shared preferences object. Set it to null
				context = null
				sharedPreferences = null
			}

		}

		/**
		 * Cancel old alarms.
		 *
		 * @param  context  Application context.
		 */
		fun cancelOldAlarms(context: Context)
		{
			// Arbitrary large number
			for (i in 1..399)
			{
				// Cancel old type of alarm
				NacScheduler.cancelOld(context, i)

				// Cancel current type of alarm
				val alarm = NacAlarm.build()
				alarm.id = i.toLong()

				NacScheduler.cancel(context, alarm)
			}
		}

		/**
		 * Close the database.
		 */
		fun close(context: Context)
		{
			// Close the database
			getInstance(context).close()

			// Clear the instance
			INSTANCE = null
		}

		/**
		 * Copy alarms from another database.
		 */
		private suspend fun copyAlarmsFromDb(
			context: Context,
			db: NacAlarmDatabase,
			importDb: NacAlarmDatabase,
			allMediaFiles: List<Uri>,
			allRingtones: TreeMap<String, String>
		): Int
		{
			NacLog.i("Copying all alarms from other database")

			// Get the device context
			val deviceContext = getDeviceProtectedStorageContext(context)

			// Get the dao and all alarms
			val alarmDao = db.alarmDao()
			val alarmCreatedStatisticDao = db.alarmCreatedStatisticDao()
			val allAlarms = alarmDao.getAllAlarms()

			// Keep track of the number of the number of alarms that have their media cleared
			// because the file does not exist on this device
			var clearedMediaNum = 0

			// Copy all alarms that do not (fuzzy) match any existing alarms
			importDb.alarmDao().getAllAlarms().forEach { a ->

				// Make sure none of the alarms in the database already match the
				// one that will be inserted
				if (allAlarms.all { !it.fuzzyEquals(a) })
				{
					clearedMediaNum += a.updateMediaFromDb(deviceContext, allMediaFiles, allRingtones)

					// Clear the ID
					a.id = 0

					// Insert the alarm
					val rowId = alarmDao.insert(a)

					// The insert worked. Schedule the alarm
					if (rowId > 0)
					{
						a.id = rowId
						NacScheduler.update(context, a)
					}

					// Insert the created statistic
					alarmCreatedStatisticDao.insert(NacAlarmCreatedStatistic())

				}
			}

			// Log the number of alarms that had their media cleared
			if (clearedMediaNum > 0)
			{
				NacLog.w("Cleared media attributes from $clearedMediaNum alarms")
			}

			return clearedMediaNum
		}

		/**
		 * Copy created statistics from another database.
		 */
		private suspend fun copyCreatedStatisticsFromDb(
			db: NacAlarmDatabase,
			importDb: NacAlarmDatabase
		)
		{
			NacLog.i("Copying all created statistics from other database")

			// Get the dao and all the stats
			val dao = db.alarmCreatedStatisticDao()
			val allStats = dao.getAll()

			// Copy created statistics
			importDb.alarmCreatedStatisticDao().getAll().forEach { stat ->

				// Make sure none of the stats in the database already match the
				// one that will be inserted
				if (allStats.all { !it.equalsExceptId(stat) })
				{
					stat.id = 0
					dao.insert(stat)
				}

			}
		}

		/**
		 * Copy deleted statistics from another database.
		 */
		private suspend fun copyDeletedStatisticsFromDb(
			db: NacAlarmDatabase,
			importDb: NacAlarmDatabase
		)
		{
			NacLog.i("Copying all deleted statistics from other database")

			// Get the dao and all the stats
			val dao = db.alarmDeletedStatisticDao()
			val allStats = dao.getAll()

			// Copy deleted statistics
			importDb.alarmDeletedStatisticDao().getAll().forEach { stat ->

				// Make sure none of the stats in the database already match the
				// one that will be inserted
				if (allStats.all { !it.equalsExceptId(stat) })
				{
					stat.id = 0
					dao.insert(stat)
				}

			}
		}

		/**
		 * Copy dismissed statistics from another database.
		 */
		private suspend fun copyDismissedStatisticsFromDb(
			db: NacAlarmDatabase,
			importDb: NacAlarmDatabase
		)
		{
			NacLog.i("Copying all dismissed statistics from other database")

			// Get the dao and all the stats
			val dao = db.alarmDismissedStatisticDao()
			val allStats = dao.getAll()

			// Copy dismissed statistics
			importDb.alarmDismissedStatisticDao().getAll().forEach { stat ->

				// Make sure none of the stats in the database already match the
				// one that will be inserted
				if (allStats.all { !it.equalsExceptId(stat) })
				{
					try
					{
						stat.id = 0
						dao.insert(stat)
					}
					catch (_: SQLiteConstraintException)
					{
					}
				}

			}
		}

		/**
		 * Copy data from another database.
		 */
		suspend fun copyFromDb(
			context: Context,
			dbFile: File,
		): Int
		{
			// Open the main app database
			val db = getInstance(context)

			// Open the imported database file
			val importDb = databaseBuilder(context, NacAlarmDatabase::class.java, dbFile.path)
				.build()

			NacLog.i("Scanning for all songs and ringtones to ensure imported alarm media exists on this device")

			// Get all media files and ringtones
			val allMediaFiles = NacFileTree.getFiles(context, "", recursive = true)
			val allRingtones = NacMedia.getRingtones(context)

			// Keep track of the number of the number of alarms/timers that have their media cleared
			// because the file does not exist on this device
			var clearedMediaNum = 0

			// Copy all the alarms
			clearedMediaNum += copyAlarmsFromDb(context, db, importDb, allMediaFiles, allRingtones)

			// Copy all the timers
			clearedMediaNum += copyTimersFromDb(context, db, importDb, allMediaFiles, allRingtones)

			// Copy created statistics
			copyCreatedStatisticsFromDb(db, importDb)

			// Copy deleted statistics
			copyDeletedStatisticsFromDb(db, importDb)

			// Copy dismissed statistics
			copyDismissedStatisticsFromDb(db, importDb)

			// Copy missed statistics
			copyMissedStatisticsFromDb(db, importDb)

			// Copy snoozed statistics
			copySnoozedStatisticsFromDb(db, importDb)

			// Copy NFC tags
			copyNfcTagsFromDb(db, importDb)

			// Close the import database
			importDb.close()

			NacLog.i("Closed database after import from other database")

			return clearedMediaNum
		}

		/**
		 * Copy missed statistics from another database.
		 */
		private suspend fun copyMissedStatisticsFromDb(
			db: NacAlarmDatabase,
			importDb: NacAlarmDatabase
		)
		{
			NacLog.i("Copying all missed statistics from other database")

			// Get the dao and all the stats
			val dao = db.alarmMissedStatisticDao()
			val allStats = dao.getAll()

			// Copy missed statistics
			importDb.alarmMissedStatisticDao().getAll().forEach { stat ->

				// Make sure none of the stats in the database already match the
				// one that will be inserted
				if (allStats.all { !it.equalsExceptId(stat) })
				{
					try
					{
						stat.id = 0
						dao.insert(stat)
					}
					catch (_: SQLiteConstraintException)
					{
					}
				}

			}
		}

		/**
		 * Copy NFC tags from another database.
		 */
		private suspend fun copyNfcTagsFromDb(
			db: NacAlarmDatabase,
			importDb: NacAlarmDatabase
		)
		{
			NacLog.i("Copying all NFC tags from other database")

			// Get the dao and all the stats
			val dao = db.nfcTagDao()
			val allNfcTags = dao.getAllNfcTags()

			// Copy NFC tags
			importDb.nfcTagDao().getAllNfcTags().forEach { tag ->

				// Make sure none of the stats in the database already match the
				// one that will be inserted
				if (allNfcTags.all { !it.equalsExceptId(tag) })
				{
					tag.id = 0
					dao.insert(tag)
				}

			}
		}

		/**
		 * Copy snoozed statistics from another database.
		 */
		private suspend fun copySnoozedStatisticsFromDb(
			db: NacAlarmDatabase,
			importDb: NacAlarmDatabase
		)
		{
			NacLog.i("Copying all snoozed statistics from other database")

			// Get the dao and all the stats
			val dao = db.alarmSnoozedStatisticDao()
			val allStats = dao.getAll()

			// Copy snoozed statistics
			importDb.alarmSnoozedStatisticDao().getAll().forEach { stat ->

				// Make sure none of the stats in the database already match the
				// one that will be inserted
				if (allStats.all { !it.equalsExceptId(stat) })
				{
					try
					{
						stat.id = 0
						dao.insert(stat)
					}
					catch (_: SQLiteConstraintException)
					{
					}
				}

			}
		}

		/**
		 * Copy timers from another database.
		 */
		private suspend fun copyTimersFromDb(
			context: Context,
			db: NacAlarmDatabase,
			importDb: NacAlarmDatabase,
			allMediaFiles: List<Uri>,
			allRingtones: TreeMap<String, String>
		): Int
		{
			NacLog.i("Copying all timers from other database")

			// Get the device context
			val deviceContext = getDeviceProtectedStorageContext(context)

			// Get the dao and all timers
			val timerDao = db.timerDao()
			val allTimers = timerDao.getAllTimers()

			// Keep track of the number of the number of timers that have their media cleared
			// because the file does not exist on this device
			var clearedMediaNum = 0

			// Copy all the timers that do not (fuzzy) match any existing alarms
			importDb.timerDao().getAllTimers().forEach { t ->

				// Make sure none of the timers in the database already match the
				// one that will be inserted
				if (allTimers.all { !it.fuzzyEquals(t) })
				{
					clearedMediaNum += t.updateMediaFromDb(deviceContext, allMediaFiles, allRingtones)

					// Clear the ID
					t.id = 0

					// Insert the timer
					timerDao.insert(t)
				}

			}

			// Log the number of timers that had their media cleared
			if (clearedMediaNum > 0)
			{
				NacLog.w("Cleared media attributes from $clearedMediaNum timers")
			}

			return clearedMediaNum
		}

		/**
		 * Delete the old database.
		 */
		protected fun deleteOldDatabase(context: Context)
		{
			// Old database does not exist
			if (!NacOldDatabase.exists(context))
			{
				return
			}

			// Get the path of the old database
			val file = context.getDatabasePath(NacOldDatabase.DATABASE_NAME)

			// Delete the old database
			file.delete()
		}

		/**
		 * Check if the Room database exists or not.
		 *
		 * @param  context  Application context.
		 *
		 * @return True if the Room database file exists, and False otherwise.
		 */
		fun exists(context: Context): Boolean
		{
			val file = getPath(context)

			return file.exists()
		}

		/**
		 * Get the database path, taking into account device protected storage.
		 */
		fun getPath(context: Context): File
		{
			// Get the context depending on if the device can use direct boot or not
			val directBootContext = getDeviceProtectedStorageContext(context)

			// Return the database path
			return directBootContext.getDatabasePath(DB_NAME)
		}

		/**
		 * Create a static instance of the database.
		 *
		 * @param  context  Application context.
		 *
		 * @return A static instance of the database.
		 */
		fun getInstance(context: Context): NacAlarmDatabase
		{
			return INSTANCE ?:
				synchronized(this)
				{
					// Get the context depending on if the device can use direct boot or not
					val deviceContext = getDeviceProtectedStorageContext(context, appContext = true)

					// Check if this is a credential context. This means this is not a device
					// protected storage context, so a valid context that could be used
					// pre-direct boot
					if (!context.isDeviceProtectedStorage)
					{
						// Get the pre-direct boot database path
						val file = context.getDatabasePath(DB_NAME)

						// Check if the database exists
						if (file.exists())
						{
							// Move the database to device protected storage
							deviceContext.moveDatabaseFrom(context, DB_NAME)
						}
					}

					// Build the instance of the database
					val instance = databaseBuilder(deviceContext, NacAlarmDatabase::class.java, DB_NAME)
						.addCallback(sDatabaseCallback)
						.build()

					// Set the static variables
					INSTANCE = instance
					Companion.context = deviceContext
					sharedPreferences =
						try
						{
							// Get the shared preferences
							NacSharedPreferences(deviceContext)
						}
						catch (_: IllegalStateException)
						{
							// Bad state
							null
						}

					// Return the instance
					instance
				}
		}

		/**
		 * Migrate data from the old database into the new database.
		 */
		protected fun migrateOldDatabase(context: Context, coroutineScope: CoroutineScope)
		{
			// Check if the old database exists
			if (!NacOldDatabase.exists(context))
			{
				return
			}

			val db = INSTANCE
			val dao = db!!.alarmDao()
			val alarms = read(context)

			// Iterate over each alarm
			for (a in alarms!!)
			{
				// Set the alarm ID to 0
				a!!.id = 0

				// Execute the stuff
				coroutineScope.launch {
					dao.insert(a)
				}
			}
		}

	}

}

/**
 * Hilt module to provide attributes from the database.
 */
@InstallIn(SingletonComponent::class)
@Module
class NacAlarmDatabaseModule
{

	/**
	 * Provide the database.
	 */
	@Singleton
	@Provides
	fun provideDatabase(@ApplicationContext context: Context) : NacAlarmDatabase
	{
		return NacAlarmDatabase.getInstance(context)
	}

	/**
	 * Provide the alarm DAO.
	 */
	@Provides
	fun provideAlarmDao(db: NacAlarmDatabase) : NacAlarmDao
	{
		return db.alarmDao()
	}

	/**
	 * Provide the created statistic DAO.
	 */
	@Provides
	fun provideCreatedStatisticDao(db: NacAlarmDatabase) : NacAlarmCreatedStatisticDao
	{
		return db.alarmCreatedStatisticDao()
	}

	/**
	 * Provide the deleted statistic DAO.
	 */
	@Provides
	fun provideDeletedStatisticDao(db: NacAlarmDatabase) : NacAlarmDeletedStatisticDao
	{
		return db.alarmDeletedStatisticDao()
	}

	/**
	 * Provide the dismissed statistic DAO.
	 */
	@Provides
	fun provideDismissedStatisticDao(db: NacAlarmDatabase) : NacAlarmDismissedStatisticDao
	{
		return db.alarmDismissedStatisticDao()
	}

	/**
	 * Provide the missed statistic DAO.
	 */
	@Provides
	fun provideMissedStatisticDao(db: NacAlarmDatabase) : NacAlarmMissedStatisticDao
	{
		return db.alarmMissedStatisticDao()
	}

	/**
	 * Provide the snoozed statistic DAO.
	 */
	@Provides
	fun provideSnoozedStatisticDao(db: NacAlarmDatabase) : NacAlarmSnoozedStatisticDao
	{
		return db.alarmSnoozedStatisticDao()
	}

	/**
	 * Provide the NFC tag DAO.
	 */
	@Provides
	fun provideNfcTagDao(db: NacAlarmDatabase) : NacNfcTagDao
	{
		return db.nfcTagDao()
	}

	/**
	 * Provide the timer DAO.
	 */
	@Provides
	fun provideTimerDao(db: NacAlarmDatabase) : NacTimerDao
	{
		return db.timerDao()
	}

}