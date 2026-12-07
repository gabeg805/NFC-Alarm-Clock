package com.nfcalarmclock.alarm.options.googlehome

import android.content.Context
import android.os.Build
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import com.google.home.DeviceType
import com.google.home.FactoryRegistry
import com.google.home.ForcePermissionFlow
import com.google.home.Home
import com.google.home.HomeClient
import com.google.home.HomeConfig
import com.google.home.HomeDevice
import com.google.home.HomeException
import com.google.home.PermissionsResultStatus
import com.google.home.PermissionsState
import com.google.home.google.ExtendedFanControl
import com.google.home.google.ExtendedFanControlTrait
import com.google.home.matter.standard.ColorTemperatureLightDevice
import com.google.home.matter.standard.DimmableLightDevice
import com.google.home.matter.standard.DimmablePlugInUnitDevice
import com.google.home.matter.standard.ExtendedColorLightDevice
import com.google.home.matter.standard.FanControl
import com.google.home.matter.standard.FanControlTrait
import com.google.home.matter.standard.FanDevice
import com.google.home.matter.standard.HeatPumpDevice
import com.google.home.matter.standard.HeatingCoolingUnitDevice
import com.google.home.matter.standard.MountedDimmableLoadControlDevice
import com.google.home.matter.standard.MountedOnOffControlDevice
import com.google.home.matter.standard.OnOff
import com.google.home.matter.standard.OnOffLightDevice
import com.google.home.matter.standard.OnOffPluginUnitDevice
import com.google.home.matter.standard.RoomAirConditionerDevice
import com.google.home.matter.standard.Thermostat
import com.google.home.matter.standard.ThermostatDevice
import com.google.home.matter.standard.ThermostatTrait
import com.nfcalarmclock.BuildConfig
import com.nfcalarmclock.log.NacLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque
import kotlin.math.roundToInt

/**
 * Google Home integration, using the Google Home APIs.
 */
object NacGoogleHome
{

	/**
	 * Whether Google Home is supported on this device. The Home APIs require
	 * Android 10+.
	 */
	@get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.Q)
	val IS_SUPPORTED: Boolean
		get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

	/**
	 * Time to wait for the permission state.
	 */
	private const val PERMISSION_TIMEOUT = 10_000L

	/**
	 * Time to wait for the homes and devices to load.
	 */
	private const val LOAD_TIMEOUT = 10_000L

	/**
	 * Time to wait for the mode of a device that was just turned on.
	 */
	private const val MODE_TIMEOUT = 5_000L

	/**
	 * Time to wait before checking or retrying a rejected command.
	 */
	private const val RETRY_DELAY = 2_000L

	/**
	 * Marker of this diagnostic build, shown in the debug report.
	 */
	private const val DEBUG_BUILD = "diag-8"

	/**
	 * Home client. Must be the same instance for the activity registration and
	 * the account linking flow.
	 */
	@Volatile
	private var client: HomeClient? = null

	/**
	 * Error of the last link attempt, or null.
	 */
	@Volatile
	var lastError: String? = null
		private set

	/**
	 * Describe an exception for the user.
	 */
	private fun describe(e: Exception): String
	{
		val error = (e as? HomeException)?.error
			?.let { "\n[${it.code}] ${it.domain} ${it.reason ?: ""} ${it.message ?: ""}" }
			?: ""
		val causes = generateSequence(e.cause) { it.cause }
			.take(5)
			.joinToString("") { "\nCaused by: $it" }

		return "$e$error$causes".trim()
	}

	/**
	 * Steps of the Google Home calls. Debug builds only.
	 */
	private val steps = ConcurrentLinkedDeque<String>()

	/**
	 * Add a step to the debug trace.
	 */
	private fun step(message: String)
	{
		NacLog.i("Google Home: $message")

		if (!BuildConfig.DEBUG)
		{
			return
		}

		val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())

		steps.add("$time $message")

		while (steps.size > 60)
		{
			steps.pollFirst()
		}
	}

	/**
	 * Steps and errors of the action that is running, kept for the run log.
	 */
	private class Trace
		: AbstractCoroutineContextElement(Trace)
	{

		companion object Key : CoroutineContext.Key<Trace>

		/**
		 * When the action started. [Units: ms]
		 */
		private val start = System.currentTimeMillis()

		/**
		 * What was done, with the time since the start.
		 */
		val steps: MutableList<String> = Collections.synchronizedList(mutableListOf())

		/**
		 * Why changes failed.
		 */
		val errors: MutableList<String> = Collections.synchronizedList(mutableListOf())

		/**
		 * Add a step.
		 */
		fun add(message: String)
		{
			val sec = (System.currentTimeMillis() - start) / 1000f

			steps.add(String.format(Locale.US, "%.1fs  %s", sec, message.trim()))
		}

	}

	/**
	 * Add a step to the debug trace, and to the run log of the action that is running.
	 */
	private suspend fun trace(message: String)
	{
		step(message)
		currentCoroutineContext()[Trace]?.add(message)
	}

	/**
	 * Add why a change failed to the run log of the action that is running.
	 */
	private suspend fun traceError(message: String)
	{
		trace(message)
		currentCoroutineContext()[Trace]?.errors?.add(message)
	}

	/**
	 * Debug report: the steps and the recent Google Home log lines of this app.
	 * Empty in release builds.
	 */
	suspend fun debugReport(): String
	{
		if (!BuildConfig.DEBUG)
		{
			return ""
		}

		// Read this app's own log. No permission is needed for that
		val log = withContext(NonCancellable + Dispatchers.IO) {
			try
			{
				val pattern = Regex("/(\\w*Home\\w*|Ghp\\w*|Permission\\w*|GmsClient|\\w*Auth\\w*|NfcAlarmClock)\\s*\\(|[Cc]onsent")
				val process = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "600", "--pid=${Process.myPid()}")
					.redirectErrorStream(true)
					.start()

				process.inputStream.bufferedReader().readLines()
					.filter { pattern.containsMatchIn(it) }
					.takeLast(50)
					.joinToString("\n")
			}
			catch (e: Exception)
			{
				"Unable to read log: $e"
			}
		}

		return "build=$DEBUG_BUILD\n\n--- steps ---\n${steps.joinToString("\n")}\n\n--- log ---\n$log".take(10000)
	}

	/**
	 * Add debug details to a link error. Debug builds only.
	 */
	private suspend fun withDebugDetails(error: String): String
	{
		if (!BuildConfig.DEBUG)
		{
			return error
		}

		val callerCancelled = !currentCoroutineContext().isActive

		return "$error\n\ncallerCancelled=$callerCancelled\n\n${debugReport()}"
	}

	/**
	 * Get the Home client.
	 */
	@RequiresApi(Build.VERSION_CODES.O_MR1)
	@Synchronized
	private fun getClient(context: Context): HomeClient?
	{
		// Already created
		client?.let { return it }

		// Create the client
		return try
		{
			val registry = FactoryRegistry(
				traits = listOf(OnOff, Thermostat, FanControl, ExtendedFanControl),
				types = listOf(
					OnOffLightDevice, DimmableLightDevice, ColorTemperatureLightDevice,
					ExtendedColorLightDevice, OnOffPluginUnitDevice, DimmablePlugInUnitDevice,
					MountedOnOffControlDevice, MountedDimmableLoadControlDevice, FanDevice,
					RoomAirConditionerDevice, ThermostatDevice, HeatPumpDevice,
					HeatingCoolingUnitDevice))
			val config = HomeConfig(coroutineContext = Dispatchers.IO, factoryRegistry = registry)

			Home.getClient(context.applicationContext, config).also { client = it }
		}
		catch (e: Exception)
		{
			NacLog.e("Google Home: unable to create client", e)
			lastError = describe(e)
			null
		}
	}

	/**
	 * Register the activity used for the account linking flow. Call in onCreate().
	 */
	fun registerActivity(activity: ComponentActivity)
	{
		if (!IS_SUPPORTED)
		{
			return
		}

		try
		{
			step("registerActivity: ${activity.javaClass.simpleName}@${Integer.toHexString(activity.hashCode())}")
			getClient(activity)?.registerActivityResultCallerForPermissions(activity)
		}
		catch (e: Exception)
		{
			NacLog.e("Google Home: unable to register activity", e)
		}
	}

	/**
	 * Whether a Google Home account is linked.
	 */
	suspend fun isLinked(context: Context): Boolean
	{
		if (!IS_SUPPORTED)
		{
			return false
		}

		return try
		{
			val state = withTimeoutOrNull(PERMISSION_TIMEOUT) {
				getClient(context)?.hasPermissions()
					?.first { it != PermissionsState.PERMISSIONS_STATE_UNINITIALIZED }
			}

			step("isLinked: hasPermissions=${state ?: "timeout"}")
			state == PermissionsState.GRANTED
		}
		catch (e: Exception)
		{
			NacLog.e("Google Home: unable to check permissions", e)
			step("isLinked: error ${describe(e)}")
			false
		}
	}

	/**
	 * Start the account linking flow.
	 *
	 * @return True if linked, and False otherwise.
	 */
	suspend fun link(context: Context, forceRelink: Boolean = false): Boolean
	{
		if (!IS_SUPPORTED)
		{
			return false
		}

		lastError = null

		return try
		{
			val homeClient = getClient(context) ?: return false
			val force = if (forceRelink) ForcePermissionFlow.FORCE_LAUNCH else ForcePermissionFlow.DO_NOT_FORCE_LAUNCH

			step("link: requestPermissions($force) started")
			val result = homeClient.requestPermissions(force)
			step("link: requestPermissions returned ${result.status} ${result.errorMessage ?: ""}")

			if (result.status != PermissionsResultStatus.SUCCESS)
			{
				NacLog.e("Google Home: link failed: ${result.status} ${result.errorMessage}")
				lastError = withDebugDetails("${result.status}: ${result.errorMessage ?: ""}".trim())
			}

			result.status == PermissionsResultStatus.SUCCESS
		}
		catch (e: Exception)
		{
			NacLog.e("Google Home: unable to link", e)
			step("link: error ${describe(e)}")
			lastError = withDebugDetails(describe(e))
			false
		}
	}

	/**
	 * Get the devices that can be controlled.
	 */
	suspend fun getDevices(context: Context): List<NacGoogleHomeDevice>
	{
		if (!IS_SUPPORTED)
		{
			return emptyList()
		}

		return try
		{
			val homeClient = getClient(context) ?: return emptyList()

			// Wait for the homes to load. Right after linking, they are still empty
			val structures = withTimeoutOrNull(LOAD_TIMEOUT) {
				homeClient.structures().first { it.isNotEmpty() }
			} ?: homeClient.structures().list()

			// Wait for the devices to load, if there is a home
			val all = if (structures.isEmpty())
			{
				emptySet()
			}
			else
			{
				withTimeoutOrNull(LOAD_TIMEOUT) {
					homeClient.devices().first { it.isNotEmpty() }
				} ?: homeClient.devices().list()
			}

			val rooms = homeClient.rooms().list().associate { it.id to it.name }

			step("getDevices: ${structures.size} homes, ${rooms.size} rooms, ${all.size} devices, "
				+ "${all.count { it.has(OnOff) }} on/off, ${all.count { it.has(Thermostat) }} thermostat")

			if (BuildConfig.DEBUG)
			{
				all.take(15).forEach {
					step("  device '${it.name}': on/off=${it.has(OnOff)}, thermostat=${it.has(Thermostat)}, "
						+ "fan=${it.has(FanControl)}, customFan=${it.has(ExtendedFanControl)}")
				}
			}

			all
				.filter { it.has(OnOff) || it.has(Thermostat) }
				.map {
					NacGoogleHomeDevice(
						id = it.id.id,
						name = it.name,
						room = it.roomId?.let { id -> rooms[id] } ?: "",
						canPower = it.has(OnOff),
						canThermostat = it.has(Thermostat),
						fanSpeeds = getFanSpeeds(it))
				}
				.sortedWith(compareBy({ it.room.lowercase() }, { it.name.lowercase() }))
		}
		catch (e: Exception)
		{
			NacLog.e("Google Home: unable to get devices", e)
			step("getDevices: error ${describe(e)}")
			emptyList()
		}
	}

	/**
	 * Run actions.
	 *
	 * @return The result of each action.
	 */
	suspend fun runActions(context: Context, actions: List<NacGoogleHomeAction>): List<NacGoogleHomeResult>
	{
		if (!IS_SUPPORTED)
		{
			return NacGoogleHomeResult.allFailed(actions, "Google Home needs Android 10 or newer")
		}

		// Get the devices. Wait until the needed ones load, since a new client
		// starts with an empty list
		val ids = actions.map { it.deviceId }.toSet()
		val devices = try
		{
			val homeClient = getClient(context)
				?: return NacGoogleHomeResult.allFailed(actions, "Unable to start Google Home: ${lastError ?: "unknown error"}")

			withTimeoutOrNull(LOAD_TIMEOUT) {
				homeClient.devices().first { set -> ids.all { id -> set.any { it.id.id == id } } }
			} ?: homeClient.devices().list()
		}
		catch (e: Exception)
		{
			NacLog.e("Google Home: unable to get devices", e)
			step("runActions: error ${describe(e)}")
			return NacGoogleHomeResult.allFailed(actions, "Unable to get the devices: ${describe(e)}")
		}

		step("runActions: ${actions.size} actions, ${devices.count { it.id.id in ids }} devices found")

		// Run each action. One that fails does not stop the others
		return actions.map { action ->

			val device = devices.firstOrNull { it.id.id == action.deviceId }

			if (device == null)
			{
				NacLog.e("Google Home: device not found: ${action.deviceName}")
				step("runActions: device not found '${action.deviceName}'")

				val error = if (devices.isEmpty())
				{
					"No devices loaded. Check that the Google account is still linked."
				}
				else
				{
					"Device not found. It may have been removed or renamed in Google Home."
				}

				NacGoogleHomeResult(action, isSuccess = false, error = error)
			}
			else
			{
				val trace = Trace()
				val isSuccess = withContext(trace) { runAction(device, action) }

				NacGoogleHomeResult(action, isSuccess, trace.steps.toList(),
					trace.errors.joinToString("\n").ifBlank { null }
						?: if (isSuccess) null else "Failed")
			}

		}
	}

	/**
	 * Get the fan speeds of a device: its own speed names, or else the standard
	 * fan modes.
	 */
	private suspend fun getFanSpeeds(device: HomeDevice): List<NacGoogleHomeFanSpeed>
	{
		// No fan
		if (!device.has(FanControl) && !device.has(ExtendedFanControl))
		{
			return emptyList()
		}

		val types = try
		{
			device.types().first()
		}
		catch (e: Exception)
		{
			step("getFanSpeeds '${device.name}': error ${describe(e)}")
			return emptyList()
		}

		val custom = types.firstNotNullOfOrNull { it.trait(ExtendedFanControl) }
			?.customFanModes?.speeds.orEmpty()

		// The device's own speeds
		if (custom.isNotEmpty())
		{
			return custom.map {
				NacGoogleHomeFanSpeed(NacGoogleHomeFanSpeed.CUSTOM_PREFIX + it.speedName, getSpeedLabel(it))
			}
		}

		// Standard fan modes
		val fan = types.firstNotNullOfOrNull { it.trait(FanControl) } ?: return emptyList()
		val modes = when (fan.fanModeSequence)
		{
			FanControlTrait.FanModeSequenceEnum.OffLowHigh -> listOf("Low", "High")
			FanControlTrait.FanModeSequenceEnum.OffLowMedHighAuto -> listOf("Auto", "Low", "Medium", "High")
			FanControlTrait.FanModeSequenceEnum.OffLowHighAuto -> listOf("Auto", "Low", "High")
			FanControlTrait.FanModeSequenceEnum.OffHighAuto -> listOf("Auto", "High")
			FanControlTrait.FanModeSequenceEnum.OffHigh -> listOf("High")
			else -> listOf("Low", "Medium", "High")
		}

		return modes.map { NacGoogleHomeFanSpeed(it) }
	}

	/**
	 * Get the name of a device's own fan speed, in the user's language if it has one.
	 */
	private fun getSpeedLabel(speed: ExtendedFanControlTrait.Speed): String
	{
		val language = Locale.getDefault().language
		val values = speed.speedValues
		val value = values.firstOrNull { Locale.forLanguageTag(it.lang).language == language }
			?: values.firstOrNull { it.lang.startsWith("en") }
			?: values.firstOrNull()

		return value?.speedSynonym?.firstOrNull()?.takeIf { it.isNotBlank() } ?: speed.speedName
	}

	/**
	 * Describe the state of a thermostat. Debug report only.
	 */
	private fun describeThermostat(t: Thermostat): String
	{
		return ("mode=${t.systemMode} seq=${t.controlSequenceOfOperation} "
			+ "heat=${t.occupiedHeatingSetpoint} cool=${t.occupiedCoolingSetpoint} "
			+ "heatLimit=${t.minHeatSetpointLimit}..${t.maxHeatSetpointLimit} "
			+ "(abs ${t.absMinHeatSetpointLimit}..${t.absMaxHeatSetpointLimit}) "
			+ "coolLimit=${t.minCoolSetpointLimit}..${t.maxCoolSetpointLimit} "
			+ "(abs ${t.absMinCoolSetpointLimit}..${t.absMaxCoolSetpointLimit}) "
			+ "deadband=${t.minSetpointDeadBand}")
	}

	/**
	 * Describe the state of a device. Debug report only.
	 */
	private fun describeState(types: Set<DeviceType>): String
	{
		val onOff = types.firstNotNullOfOrNull { it.trait(OnOff) }
		val thermostat = types.firstNotNullOfOrNull { it.trait(Thermostat) }
		val fan = types.firstNotNullOfOrNull { it.trait(FanControl) }
		val custom = types.firstNotNullOfOrNull { it.trait(ExtendedFanControl) }

		return ("on=${onOff?.onOff} ${thermostat?.let { describeThermostat(it) } ?: "no thermostat"} "
			+ "fan=${fan?.fanMode}/${fan?.fanModeSequence} customFan=${custom?.customFanMode}")
	}

	/**
	 * Run an action on a device.
	 *
	 * @return True if successful, and False otherwise.
	 */
	private suspend fun runAction(device: HomeDevice, action: NacGoogleHomeAction): Boolean
	{
		val types = try
		{
			device.types().first()
		}
		catch (e: Exception)
		{
			NacLog.e("Google Home: unable to get the device state: ${action.deviceName}", e)
			traceError("Unable to get the device state: ${describe(e)}")
			return false
		}

		val thermostat = types.firstNotNullOfOrNull { it.trait(Thermostat) }

		trace("runAction '${action.deviceName}': power=${action.power} mode=${action.mode} "
			+ "temp=${action.temperatureC} fan=${action.fanSpeed}")

		if (BuildConfig.DEBUG)
		{
			trace("  before: ${describeState(types)}")
		}

		// Each change on its own, so one that fails does not stop the others
		var isSuccess = true

		// Turn on first, so the other changes apply
		if (action.power == NacGoogleHomePower.ON)
		{
			isSuccess = runStep(action, "power") { setPower(device, true) } && isSuccess
		}

		// Mode and temperature
		if ((action.mode != NacGoogleHomeMode.UNCHANGED) || (action.temperatureC != null))
		{
			isSuccess = runStep(action, "thermostat") {

				thermostat ?: return@runStep false

				// Mode is unknown while off, and it picks the heating or cooling
				// setpoint. Wait for it after turning on
				val isModeUnknown = (thermostat.systemMode == null)
					|| (thermostat.systemMode == ThermostatTrait.SystemModeEnum.Off)
				val current = if ((action.mode == NacGoogleHomeMode.UNCHANGED) && isModeUnknown
					&& (action.power == NacGoogleHomePower.ON))
				{
					awaitSystemMode(device) ?: thermostat
				}
				else
				{
					thermostat
				}

				updateThermostat(device, current, action)
				true

			} && isSuccess
		}

		// Fan speed
		if (action.fanSpeed != null)
		{
			isSuccess = runStep(action, "fan") { setFanSpeed(device, types, action.fanSpeed) } && isSuccess
		}

		// Turn off last
		if (action.power == NacGoogleHomePower.OFF)
		{
			isSuccess = runStep(action, "power") { setPower(device, false) } && isSuccess
		}

		// State after the changes, to compare
		if (BuildConfig.DEBUG)
		{
			runStep(action, "after") {
				delay(3000)
				trace("  after: ${describeState(device.types().first())}")
				true
			}
		}

		return isSuccess
	}

	/**
	 * Run one step of an action.
	 *
	 * @return True if successful, and False otherwise.
	 */
	private suspend fun runStep(action: NacGoogleHomeAction, name: String, block: suspend () -> Boolean): Boolean
	{
		return try
		{
			block().also { isSuccess ->

				if (!isSuccess)
				{
					NacLog.e("Google Home: $name not supported: ${action.deviceName}")
					traceError("$name: not supported by this device")
				}

			}
		}
		catch (e: Exception)
		{
			// Stopped, e.g. the service timed out. Not an error of the device
			if (!currentCoroutineContext().isActive)
			{
				traceError("$name: stopped (timed out)")
				throw e
			}

			NacLog.e("Google Home: $name failed: ${action.deviceName}", e)
			traceError("$name: ${describe(e)}")
			false
		}
	}

	/**
	 * Send a command. If the device rejects it, wait, then send it once more,
	 * unless the device is in the wanted state by then. Some devices reject a
	 * command while busy, or when it changes nothing.
	 */
	private suspend fun send(device: HomeDevice, name: String,
		isDone: (Set<DeviceType>) -> Boolean, command: suspend () -> Unit)
	{
		try
		{
			command()
		}
		catch (e: HomeException)
		{
			trace("  $name rejected: ${describe(e)}")
			delay(RETRY_DELAY)

			if (isDone(device.types().first()))
			{
				trace("  $name already done")
				return
			}

			trace("  $name retry")
			command()
		}
	}

	/**
	 * Turn a device on or off. Skipped if it already is, since some devices
	 * reject the command then.
	 *
	 * @return True if successful, and False otherwise.
	 */
	private suspend fun setPower(device: HomeDevice, on: Boolean): Boolean
	{
		val onOff = device.types().first().firstNotNullOfOrNull { it.trait(OnOff) } ?: return false

		// Already in that state
		if (onOff.onOff == on)
		{
			trace("  power already ${if (on) "on" else "off"}")
			return true
		}

		send(device, "power ${if (on) "on" else "off"}",
			isDone = { types -> types.firstNotNullOfOrNull { it.trait(OnOff) }?.onOff == on }) {
			if (on) onOff.on() else onOff.off()
		}

		return true
	}

	/**
	 * Wait for a thermostat to report a mode other than off.
	 *
	 * @return The thermostat, or null if it did not report one in time.
	 */
	private suspend fun awaitSystemMode(device: HomeDevice): Thermostat?
	{
		val thermostat = withTimeoutOrNull(MODE_TIMEOUT) {
			device.types()
				.map { types -> types.firstNotNullOfOrNull { it.trait(Thermostat) } }
				.first { t ->
					val mode = t?.systemMode

					(mode != null) && (mode != ThermostatTrait.SystemModeEnum.Off)
				}
		}

		trace("  mode after turning on: ${thermostat?.systemMode ?: "timeout"}")

		return thermostat
	}

	/**
	 * Whether a mode uses the cooling setpoint, and not the heating one.
	 */
	private fun isCoolMode(thermostat: Thermostat, mode: ThermostatTrait.SystemModeEnum?): Boolean
	{
		return when (mode)
		{
			ThermostatTrait.SystemModeEnum.Heat, ThermostatTrait.SystemModeEnum.EmergencyHeat -> false

			ThermostatTrait.SystemModeEnum.Cool, ThermostatTrait.SystemModeEnum.Precooling,
			ThermostatTrait.SystemModeEnum.Dry, ThermostatTrait.SystemModeEnum.FanOnly,
			ThermostatTrait.SystemModeEnum.Sleep -> true

			// Off, auto or unknown. Use cooling if the device can cool
			else -> when (thermostat.controlSequenceOfOperation)
			{
				ThermostatTrait.ControlSequenceOfOperationEnum.HeatingOnly,
				ThermostatTrait.ControlSequenceOfOperationEnum.HeatingWithReheat -> false

				ThermostatTrait.ControlSequenceOfOperationEnum.CoolingOnly,
				ThermostatTrait.ControlSequenceOfOperationEnum.CoolingWithReheat -> true

				else -> (thermostat.occupiedCoolingSetpoint != null) || (thermostat.occupiedHeatingSetpoint == null)
			}
		}
	}

	/**
	 * Update the mode and temperature of a thermostat.
	 */
	private suspend fun updateThermostat(device: HomeDevice, thermostat: Thermostat, action: NacGoogleHomeAction)
	{
		// Mode to use. When unchanged, use the current mode to pick the setpoint
		val mode = when (action.mode)
		{
			NacGoogleHomeMode.HEAT -> ThermostatTrait.SystemModeEnum.Heat
			NacGoogleHomeMode.COOL -> ThermostatTrait.SystemModeEnum.Cool
			NacGoogleHomeMode.UNCHANGED -> null
		}
		val isCool = isCoolMode(thermostat, mode ?: thermostat.systemMode)

		// Set the mode on its own and first, since some devices keep a
		// setpoint for each mode
		if (mode != null)
		{
			trace("  set mode=$mode")
			send(device, "mode", isDone = { types -> types.thermostat()?.systemMode == mode }) {
				thermostat.update { setSystemMode(mode) }
			}
		}

		// Temperature in 0.01 °C, within the device limits
		val temperature = action.temperatureC ?: return
		val value = (temperature * 100).roundToInt()
		val min = if (isCool) thermostat.minCoolSetpointLimit ?: thermostat.absMinCoolSetpointLimit
			else thermostat.minHeatSetpointLimit ?: thermostat.absMinHeatSetpointLimit
		val max = if (isCool) thermostat.maxCoolSetpointLimit ?: thermostat.absMaxCoolSetpointLimit
			else thermostat.maxHeatSetpointLimit ?: thermostat.absMaxHeatSetpointLimit
		val low = min?.toInt() ?: Short.MIN_VALUE.toInt()
		val high = max?.toInt() ?: Short.MAX_VALUE.toInt()
		val setpoint = (if (low <= high) value.coerceIn(low, high) else value).toShort()

		trace("  set ${if (isCool) "cool" else "heat"}=$setpoint (asked $value, limit $min..$max)")

		send(device, "temperature", isDone = { types ->
			val now = types.thermostat()
			(if (isCool) now?.occupiedCoolingSetpoint else now?.occupiedHeatingSetpoint) == setpoint
		}) {
			thermostat.update {
				if (isCool)
				{
					setOccupiedCoolingSetpoint(setpoint)
				}
				else
				{
					setOccupiedHeatingSetpoint(setpoint)
				}
			}
		}
	}

	/**
	 * Thermostat of a device.
	 */
	private fun Set<DeviceType>.thermostat(): Thermostat?
	{
		return firstNotNullOfOrNull { it.trait(Thermostat) }
	}

	/**
	 * Set the fan speed of a device.
	 *
	 * @return True if successful, and False otherwise.
	 */
	private suspend fun setFanSpeed(device: HomeDevice, types: Set<DeviceType>, value: String): Boolean
	{
		trace("  set fan=$value")

		// The device's own speed name
		if (value.startsWith(NacGoogleHomeFanSpeed.CUSTOM_PREFIX))
		{
			val custom = types.firstNotNullOfOrNull { it.trait(ExtendedFanControl) } ?: return false
			val name = value.removePrefix(NacGoogleHomeFanSpeed.CUSTOM_PREFIX)

			send(device, "fan", isDone = { now ->
				now.firstNotNullOfOrNull { it.trait(ExtendedFanControl) }?.customFanMode == name
			}) {
				custom.update { setCustomFanMode(name) }
			}

			return true
		}

		// Standard fan mode
		val fan = types.firstNotNullOfOrNull { it.trait(FanControl) } ?: return false
		val mode = FanControlTrait.FanModeEnum.entries.firstOrNull { it.name == value } ?: return false

		send(device, "fan", isDone = { now ->
			now.firstNotNullOfOrNull { it.trait(FanControl) }?.fanMode == mode
		}) {
			fan.update { setFanMode(mode) }
		}

		return true
	}

}
