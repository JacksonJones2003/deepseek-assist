package com.deepseek.assist

import android.content.Context
import android.util.Log
import com.google.home.ConnectivityState
import com.google.home.DeviceType
import com.google.home.DeviceTypeFactory
import com.google.home.FactoryRegistry
import com.google.home.Home
import com.google.home.HomeClient
import com.google.home.HomeConfig
import com.google.home.HomeDevice
import com.google.home.HomeException
import com.google.home.Id
import com.google.home.PermissionsState
import com.google.home.Trait
import com.google.home.google.GoogleAudioVideoReceiverDevice
import com.google.home.google.GoogleCoffeeMakerDevice
import com.google.home.google.GoogleGameConsoleDevice
import com.google.home.google.GoogleScreenDevice
import com.google.home.matter.standard.CastingVideoPlayerDevice
import com.google.home.google.GoogleDeviceGroupDevice
import com.google.home.google.GoogleDisplayDevice
import com.google.home.google.GoogleFireplaceDevice
import com.google.home.google.GoogleKettleDevice
import com.google.home.google.GooglePowerControlDevice
import com.google.home.google.GoogleSetTopBoxDevice
import com.google.home.google.GoogleSoundbarDevice
import com.google.home.google.GoogleSpeakerGroupDevice
import com.google.home.google.GoogleStreamingBoxDevice
import com.google.home.google.GoogleStreamingStickDevice
import com.google.home.google.GoogleTVDevice
import com.google.home.google.MediaActivityState
import com.google.home.google.MediaActivityStateTrait
import com.google.home.matter.standard.AirPurifierDevice
import com.google.home.matter.standard.BasicVideoPlayerDevice
import com.google.home.matter.standard.ColorTemperatureLightDevice
import com.google.home.matter.standard.DimmableLightDevice
import com.google.home.matter.standard.DimmablePlugInUnitDevice
import com.google.home.matter.standard.DimmerSwitchDevice
import com.google.home.matter.standard.ExtendedColorLightDevice
import com.google.home.matter.standard.FanDevice
import com.google.home.matter.standard.LevelControl
import com.google.home.matter.standard.LevelControlTrait
import com.google.home.matter.standard.MediaPlayback
import com.google.home.matter.standard.MediaPlaybackTrait
import com.google.home.matter.standard.MountedDimmableLoadControlDevice
import com.google.home.matter.standard.MountedOnOffControlDevice
import com.google.home.matter.standard.OnOff
import com.google.home.matter.standard.OnOffLightDevice
import com.google.home.matter.standard.OnOffLightSwitchDevice
import com.google.home.matter.standard.OnOffPluginUnitDevice
import com.google.home.matter.standard.RoomAirConditionerDevice
import com.google.home.matter.standard.SpeakerDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * Headless Google Home control through Google's Home APIs (Play services): no app opens, the
 * screen can stay off. Java code calls the blocking @JvmStatic functions from a worker thread.
 * Access is granted once on Google's consent screen (HomeSetupActivity).
 */
object HomeApi {
    private const val TAG = "HomeApi"

    /** One device as the assistant sees it. */
    class Dev(
        @JvmField val id: String,
        @JvmField val name: String,
        @JvmField val room: String,
        /** light, plug, switch, fan, tv, console, speaker, purifier, ac or device */
        @JvmField val kind: String,
        /** true when it has an on/off control (even if its current state is unknown) */
        @JvmField val switchable: Boolean,
        /** current on/off state; null when unknown or not switchable (TVs often don't report it) */
        @JvmField val on: Boolean?,
        /** brightness 0-100, or -1 when it can't be dimmed */
        @JvmField val level: Int,
        @JvmField val online: Boolean,
    )

    /** Device types to read. Types not listed here are invisible to the app. */
    private val TYPES: List<DeviceTypeFactory<out DeviceType>> = listOf(
        OnOffLightDevice, DimmableLightDevice, ColorTemperatureLightDevice, ExtendedColorLightDevice,
        OnOffPluginUnitDevice, DimmablePlugInUnitDevice, MountedOnOffControlDevice,
        MountedDimmableLoadControlDevice, OnOffLightSwitchDevice, DimmerSwitchDevice, FanDevice,
        AirPurifierDevice, RoomAirConditionerDevice, SpeakerDevice, BasicVideoPlayerDevice,
        GoogleTVDevice, GoogleDisplayDevice, GoogleSetTopBoxDevice, GoogleStreamingBoxDevice,
        GoogleStreamingStickDevice, GoogleSoundbarDevice, GoogleSpeakerGroupDevice,
        GoogleDeviceGroupDevice, GooglePowerControlDevice, GoogleFireplaceDevice, GoogleKettleDevice,
        GoogleCoffeeMakerDevice, GoogleGameConsoleDevice, GoogleAudioVideoReceiverDevice,
        GoogleScreenDevice, CastingVideoPlayerDevice,
    )

    @Volatile
    private var client: HomeClient? = null

    /** The one Home client for the app (Google asks for a single instance). */
    @JvmStatic
    fun client(ctx: Context): HomeClient {
        client?.let { return it }
        synchronized(this) {
            client?.let { return it }
            val config = HomeConfig(
                coroutineContext = Dispatchers.IO,
                factoryRegistry = FactoryRegistry(
                    traits = listOf(OnOff, LevelControl, MediaPlayback, MediaActivityState), types = TYPES),
            )
            return Home.getClient(ctx.applicationContext, config).also { client = it }
        }
    }

    /** "granted", "not_granted", "unavailable" or "error: ...". */
    @JvmStatic
    fun permission(ctx: Context): String = call(10_000) {
        when (client(ctx).hasPermissions().first { it != PermissionsState.PERMISSIONS_STATE_UNINITIALIZED }) {
            PermissionsState.GRANTED -> "granted"
            PermissionsState.NOT_GRANTED -> "not_granted"
            else -> "unavailable"
        }
    }

    /** Every device the user shared with the app, with its room and current state. */
    @JvmStatic
    fun devices(ctx: Context): List<Dev> {
        var out: List<Dev> = emptyList()
        val status = call(20_000) {
            val c = client(ctx)
            val rooms = c.rooms().list().associate { it.id.id to it.name }
            out = c.devices().list().map { describe(it, rooms) }
                .sortedWith(compareBy({ it.room.lowercase() }, { it.name.lowercase() }))
            "ok"
        }
        if (status != "ok") Log.w(TAG, "device list failed: $status")
        return out
    }

    /** Turns a device on or off. Returns "ok" or why it failed. */
    @JvmStatic
    fun setOn(ctx: Context, id: String, on: Boolean): String = call(15_000) {
        val onOff = traits(ctx, id).filterIsInstance<OnOff>().firstOrNull()
            ?: return@call "it has no on/off control"
        if (on) onOff.on() else onOff.off()
        "ok"
    }

    /** Flips a device whose current state isn't known (many TVs don't report it). */
    @JvmStatic
    fun toggle(ctx: Context, id: String): String = call(15_000) {
        val onOff = traits(ctx, id).filterIsInstance<OnOff>().firstOrNull()
            ?: return@call "it has no on/off control"
        onOff.toggle()
        "ok"
    }

    /** Sets brightness (1-100%), turning the light on if needed. Returns "ok" or why it failed. */
    @JvmStatic
    fun setLevel(ctx: Context, id: String, percent: Int): String = call(15_000) {
        val level = traits(ctx, id).filterIsInstance<LevelControl>().firstOrNull()
            ?: return@call "it can't be dimmed"
        val v = (percent.coerceIn(1, 100) * 254 + 50) / 100
        level.moveToLevelWithOnOff(
            v.coerceIn(1, 254).toUByte(), null,
            LevelControlTrait.OptionsBitmap(), LevelControlTrait.OptionsBitmap(),
        )
        "ok"
    }

    private suspend fun traits(ctx: Context, id: String): List<Trait> {
        val device = client(ctx).devices().get(Id.of(id)) ?: return emptyList()
        return specificFirst(device.types().first()).flatMap { it.traits() }
    }

    private suspend fun describe(d: HomeDevice, rooms: Map<String, String>): Dev {
        val types: Set<DeviceType> = try {
            withTimeout(5_000) { d.types().first() }
        } catch (e: Exception) {
            emptySet()
        }
        val traits = specificFirst(types).flatMap { it.traits() }
        val onOffs = traits.filterIsInstance<OnOff>()
        val onOff = onOffs.firstOrNull()
        // TVs often leave on/off unreported; what's playing tells us instead.
        val playback = traits.filterIsInstance<MediaPlayback>().firstNotNullOfOrNull { it.currentState }
        val activity = traits.filterIsInstance<MediaActivityState>().firstNotNullOfOrNull { it.activityState }
        val reported = onOffs.firstNotNullOfOrNull { it.onOff }
        val isOn: Boolean? = reported ?: when {
            playback == MediaPlaybackTrait.PlaybackStateEnum.Playing
                    || playback == MediaPlaybackTrait.PlaybackStateEnum.Paused
                    || playback == MediaPlaybackTrait.PlaybackStateEnum.Buffering -> true
            activity == MediaActivityStateTrait.ActivityState.Active -> true
            activity == MediaActivityStateTrait.ActivityState.Standby -> false
            else -> null
        }
        val level = traits.filterIsInstance<LevelControl>().firstOrNull()
        val pct = level?.currentLevel?.let { (it.toInt() * 100 + 127) / 254 } ?: -1
        val state = d.sourceConnectivity.connectivityState
        val online = state == ConnectivityState.ONLINE || state == ConnectivityState.PARTIALLY_ONLINE
                || state == ConnectivityState.UNKNOWN
        val room = d.roomId?.let { rooms[it.id] } ?: ""
        val dev = Dev(d.id.id, d.name, room, kindOf(types), onOff != null, isOn, pct, online)
        Log.i(TAG, "device '${dev.name}' room='${dev.room}' kind=${dev.kind} switchable=${dev.switchable} " +
                "on=${dev.on} (reported=${onOffs.map { it.onOff }} playback=$playback activity=$activity) " +
                "level=${dev.level} online=$online types=${types.map { it.javaClass.simpleName }}")
        return dev
    }

    /** A TV or Xbox also lists a Speaker type with its own on/off; use the TV/console one first. */
    private fun specificFirst(types: Set<DeviceType>): List<DeviceType> =
        types.sortedBy { if (it.javaClass.simpleName == "SpeakerDevice") 1 else 0 }

    private fun kindOf(types: Set<DeviceType>): String {
        // An Xbox or TV also lists a Speaker type; prefer the more specific one.
        val ordered = types.sortedBy { if (it.javaClass.simpleName == "SpeakerDevice") 1 else 0 }
        val primary = ordered.firstOrNull { it.metadata.isPrimaryType && it.javaClass.simpleName != "SpeakerDevice" }
            ?: ordered.firstOrNull() ?: return "device"
        val n = primary.javaClass.simpleName
        return when {
            n.contains("GameConsole") -> "console"
            n.contains("Switch") -> "switch"
            n.contains("Light") -> "light"
            n.contains("PlugIn") || n.contains("PluginUnit") || n.contains("PowerControl")
                    || n.contains("Mounted") -> "plug"
            n.contains("Fan") -> "fan"
            n.contains("Purifier") -> "purifier"
            n.contains("AirConditioner") -> "ac"
            n.contains("TV") || n.contains("Video") || n.contains("Display") || n.contains("SetTopBox")
                    || n.contains("Streaming") || n.contains("Screen") || n.contains("AudioVideo") -> "tv"
            n.contains("Speaker") || n.contains("Soundbar") -> "speaker"
            else -> "device"
        }
    }

    /** Runs a Home API call with a deadline; errors come back as text instead of exceptions. */
    private fun call(timeoutMs: Long, block: suspend CoroutineScope.() -> String): String = try {
        runBlocking(Dispatchers.IO) { withTimeout(timeoutMs) { block() } }
    } catch (e: TimeoutCancellationException) {
        "error: Google Home didn't answer in time"
    } catch (e: HomeException) {
        Log.w(TAG, "Home API error", e)
        "error: " + (e.message ?: e.error.toString())
    } catch (e: Exception) {
        Log.w(TAG, "Home API failure", e)
        "error: " + (e.message ?: e.javaClass.simpleName)
    }
}
