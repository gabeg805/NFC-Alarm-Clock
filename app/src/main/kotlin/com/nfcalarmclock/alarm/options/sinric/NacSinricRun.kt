package com.nfcalarmclock.alarm.options.sinric

import android.content.Context
import android.util.AtomicFile
import com.nfcalarmclock.alarm.db.NacAlarm
import com.nfcalarmclock.log.NacLog
import com.nfcalarmclock.system.NacCalendar
import com.nfcalarmclock.system.getDeviceProtectedStorageContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What started a Sinric Pro trigger.
 */
enum class NacSinricTrigger
{
	BEFORE_ALARM,
	TEST
}

/**
 * One Sinric Pro trigger, as saved in the log.
 *
 * @param time When it finished. [Units: ms since epoch]
 * @param alarm Time and name of the alarm, e.g. "07:30 Work". Empty for a test.
 * @param steps What was done, in order.
 * @param error Why it failed, or null.
 */
data class NacSinricRun(
	val time: Long,
	val alarm: String,
	val trigger: NacSinricTrigger,
	val isSuccess: Boolean,
	val steps: List<String>,
	val error: String?
)
{

	/**
	 * Convert to JSON.
	 */
	fun toJson(): JSONObject
	{
		return JSONObject()
			.put(KEY_TIME, time)
			.put(KEY_ALARM, alarm)
			.put(KEY_TRIGGER, trigger.name)
			.put(KEY_SUCCESS, isSuccess)
			.put(KEY_STEPS, JSONArray(steps))
			.put(KEY_ERROR, error ?: JSONObject.NULL)
	}

	companion object
	{

		private const val KEY_TIME = "time"
		private const val KEY_ALARM = "alarm"
		private const val KEY_TRIGGER = "trigger"
		private const val KEY_SUCCESS = "ok"
		private const val KEY_STEPS = "steps"
		private const val KEY_ERROR = "error"

		/**
		 * Create from JSON. Null if it is not a valid run.
		 */
		fun fromJson(json: JSONObject): NacSinricRun?
		{
			return try
			{
				val steps = json.optJSONArray(KEY_STEPS) ?: JSONArray()

				NacSinricRun(
					time = json.getLong(KEY_TIME),
					alarm = json.optString(KEY_ALARM),
					trigger = NacSinricTrigger.valueOf(json.getString(KEY_TRIGGER)),
					isSuccess = json.optBoolean(KEY_SUCCESS),
					steps = (0 until steps.length()).map { steps.optString(it) },
					error = if (json.isNull(KEY_ERROR)) null else json.optString(KEY_ERROR))
			}
			catch (e: Exception)
			{
				null
			}
		}

	}

}

/**
 * Log of the Sinric Pro triggers. Always kept, even when debug mode is off.
 *
 * Saved in device protected storage, so triggers before the phone is unlocked are
 * kept too.
 */
object NacSinricRunLog
{

	/**
	 * Most runs to keep.
	 */
	const val MAX_RUNS = 200

	/**
	 * Most steps to keep of each run.
	 */
	private const val MAX_STEPS = 40

	/**
	 * Most characters of a step or an error.
	 */
	private const val MAX_LENGTH = 1000

	/**
	 * Name of the log file.
	 */
	private const val FILE_NAME = "sinric_runs.json"

	/**
	 * Name of the old Google Home log file, deleted on first use.
	 */
	private const val OLD_FILE_NAME = "google_home_runs.json"

	/**
	 * Changes each time the log changes.
	 */
	private val _version = MutableStateFlow(0)
	val version: StateFlow<Int> = _version.asStateFlow()

	/**
	 * Get the log file. Deletes the old Google Home log.
	 */
	private fun getFile(context: Context): AtomicFile
	{
		val dir = getDeviceProtectedStorageContext(context).filesDir
		val old = File(dir, OLD_FILE_NAME)

		if (old.exists())
		{
			old.delete()
		}

		return AtomicFile(File(dir, FILE_NAME))
	}

	/**
	 * Get all runs, newest first.
	 */
	@Synchronized
	fun getAll(context: Context): List<NacSinricRun>
	{
		val file = getFile(context)

		if (!file.baseFile.exists())
		{
			return emptyList()
		}

		return try
		{
			val array = JSONArray(String(file.readFully(), Charsets.UTF_8))

			(0 until array.length()).mapNotNull { i ->
				array.optJSONObject(i)?.let { NacSinricRun.fromJson(it) }
			}
		}
		catch (e: Exception)
		{
			NacLog.e("Unable to read the Sinric Pro log", e)
			emptyList()
		}
	}

	/**
	 * Add a run. Drops the oldest runs past the limit.
	 */
	@Synchronized
	fun add(context: Context, run: NacSinricRun)
	{
		val runs = (listOf(run) + getAll(context)).take(MAX_RUNS)

		write(context, runs)
	}

	/**
	 * Delete all runs.
	 */
	@Synchronized
	fun clear(context: Context)
	{
		getFile(context).delete()
		_version.value++
	}

	/**
	 * Save a trigger. Runs on the IO thread.
	 */
	suspend fun record(context: Context, alarm: NacAlarm?, trigger: NacSinricTrigger,
		isSuccess: Boolean, steps: List<String>, error: String?) = withContext(Dispatchers.IO)
	{
		val alarmName = alarm?.let {
			"${NacCalendar.getClockTime(context, it.hour, it.minute)} ${it.name}".trim()
		} ?: ""
		val run = NacSinricRun(
			time = System.currentTimeMillis(),
			alarm = alarmName,
			trigger = trigger,
			isSuccess = isSuccess,
			steps = steps.takeLast(MAX_STEPS).map { it.take(MAX_LENGTH) },
			error = error?.take(MAX_LENGTH))

		try
		{
			add(context, run)
		}
		catch (e: Exception)
		{
			// The log must never stop the trigger or the alarm
			NacLog.e("Unable to save the Sinric Pro log", e)
		}
	}

	/**
	 * Write the runs to the file.
	 */
	private fun write(context: Context, runs: List<NacSinricRun>)
	{
		val file = getFile(context)
		val stream = file.startWrite()

		try
		{
			val json = JSONArray().apply { runs.forEach { put(it.toJson()) } }

			stream.write(json.toString().toByteArray(Charsets.UTF_8))
			file.finishWrite(stream)
		}
		catch (e: Exception)
		{
			file.failWrite(stream)
			throw e
		}

		_version.value++
	}

}
