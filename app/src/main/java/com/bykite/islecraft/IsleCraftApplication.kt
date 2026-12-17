package com.bykite.islecraft

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.bykite.islecraft.audio.IsleSoundEngine
import com.bykite.islecraft.islecore.*
import com.bykite.islecraft.perf.IsleFrameMonitor
import com.bykite.islecraft.spatial.IsleProceduralTextures
import com.pico.spatial.ui.foundation.dsl.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.Locale

class IsleCraftApplication : Application() {
    private var startedActivities = 0
    private lateinit var startup: SceneStartup
    private var initialized = false
    // A container can compose before the first Activity.onStart.
    private val foreground = MutableStateFlow(true)

    private fun memoryInfo(): ActivityManager.MemoryInfo {
        val info = ActivityManager.MemoryInfo()
        getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
        return info
    }

    private fun initializeIsland(prewarm: Boolean) {
        if (initialized) return
        IsleCraftStore.initStorage(this)
        if (prewarm) {
            IsleProceduralTextures.prewarmAsync(IsleStyle.JIANGNAN)
            IsleSoundEngine.warmUp()
        }
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            registerDebugCommandReceiver()
        }
        initialized = true
    }

    private fun mayMount(lowSwap: Boolean = false): Boolean {
        if (startup.admitted) return true
        val info = memoryInfo()
        return startup.canMount(SystemClock.uptimeMillis(), info.lowMemory, info.availMem - info.threshold, lowSwap)
    }

    internal fun readyForWindow() = initialized && (startup.admitted || foreground.value && mayMount())

    internal suspend fun awaitWindow() = withContext(Dispatchers.Main.immediate) {
        val since = SystemClock.uptimeMillis()
        while (true) {
            if (!foreground.value) foreground.first { it }
            val checkSwap = startup.monitorSwap && !startup.admitted
            val lowSwap = checkSwap && withContext(Dispatchers.IO) {
                try {
                    java.io.File("/proc/meminfo").useLines { SceneStartup.lowSwap(it) }
                } catch (_: java.io.IOException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
            if (!foreground.value) continue
            if (mayMount(lowSwap)) break
            delay(if (checkSwap) 750L else SceneStartup.POLL_MS)
        }
        // First use generates just the selected assets. Avoid competing prewarm workers here.
        initializeIsland(prewarm = false)
        Log.i("IsleCraft", "event=startup_resume waitMs=${SystemClock.uptimeMillis() - since}")
    }

    private fun releaseInactiveResources() {
        IsleFrameMonitor.stop()
        if (!initialized) return
        IsleCraftStore.stopTimelapseIfRunning()
        IsleCraftStore.trimRenderCaches()
        IsleSoundEngine.release()
    }

    override fun onCreate() {
        super.onCreate()
        Log.i("IsleCraft", "IsleCraftApplication onCreate: booting PICO Spatial app V2.0.1")
        val info = memoryInfo()
        val uptime = SystemClock.uptimeMillis()
        startup = SceneStartup(info.totalMem, uptime)
        val headroom = info.availMem - info.threshold
        val prewarm = startup.canPrewarm(info.lowMemory, headroom)
        Log.i("IsleCraft", "event=startup_memory uptimeMs=$uptime totalMiB=${info.totalMem / 1048576} headroomMiB=${headroom / 1048576} low=${info.lowMemory} prewarm=$prewarm")
        if (prewarm) initializeIsland(prewarm = true)
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: Activity) {
                    if (startedActivities == 0) {
                        foreground.value = true
                        IsleFrameMonitor.start()
                    }
                    startedActivities++
                }

                override fun onActivityStopped(activity: Activity) {
                    startedActivities = (startedActivities - 1).coerceAtLeast(0)
                    if (startedActivities == 0) {
                        foreground.value = false
                        startup.pause()
                        releaseInactiveResources()
                    }
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
                override fun onActivityResumed(activity: Activity) {}
                override fun onActivityPaused(activity: Activity) {}
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
                override fun onActivityDestroyed(activity: Activity) {}
            },
        )
        // SpatialStubActivity.onCreate expects its containers to be registered synchronously.
        launch(this::mainApp)
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            releaseInactiveResources()
        } else if (initialized && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            IsleCraftStore.trimRenderCaches()
            IsleSoundEngine.release()
        }
    }

    override fun onTerminate() {
        releaseInactiveResources()
        super.onTerminate()
    }

    private fun registerDebugCommandReceiver() {
        val mainHandler = Handler(Looper.getMainLooper())
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val cmd = intent.getStringExtra("cmd")?.lowercase() ?: return
                val value = intent.getStringExtra("val")?.lowercase().orEmpty()
                mainHandler.post {
                    when (cmd) {
                        "time" -> TimeOfDay.entries.firstOrNull { it.id == value }?.let(IsleCraftStore::setTimeOfDay)
                        "style" -> IsleStyle.entries.firstOrNull { it.id == value }?.let(IsleCraftStore::setStyle)
                        "preset" -> IsleCraftStore.loadPreset(IslePresets.byId(value))
                        "camera" -> DioramaCameraPreset.entries.firstOrNull { it.id == value }?.let(IsleCraftStore::setCameraPreset)
                        "brush" -> IsleCraftStore.setBrush(CellType.fromId(value))
                        "layer" -> IsleCraftStore.setLayer(intent.getIntExtra("y", 0))
                        "cutaway" -> when (value) {
                            "on", "true", "1" -> IsleCraftStore.toggleCutaway(true)
                            "off", "false", "0" -> IsleCraftStore.toggleCutaway(false)
                            else -> IsleCraftStore.toggleCutaway()
                        }
                        "timelapse" -> IsleCraftStore.startOrStopTimelapse()
                        "guided_tour" -> IsleCraftStore.startOrStopGuidedTour()
                        "spark" -> IsleCraftStore.triggerInspirationSpark()
                        "zen" -> when (value) {
                            "on", "true", "1" -> IsleCraftStore.toggleZenMode(true)
                            "off", "false", "0" -> IsleCraftStore.toggleZenMode(false)
                            else -> IsleCraftStore.toggleZenMode()
                        }
                        "raw_mesh" -> when (value) {
                            "on", "true", "1" -> IsleCraftStore.setPreferRawMesh(true)
                            "off", "false", "0" -> IsleCraftStore.setPreferRawMesh(false)
                        }
                        "frame_reset" -> {
                            IsleFrameMonitor.reset()
                            Log.i("IsleCraftPerf", "event=ui_frame_reset")
                        }
                        "frame_stats" -> {
                            val scenario = value.ifBlank { "live" }
                            IsleFrameMonitor.logSnapshot(scenario)
                        }
                        "mute" -> when (value) {
                            "on", "true", "1" -> IsleCraftStore.toggleMute(true)
                            "off", "false", "0" -> IsleCraftStore.toggleMute(false)
                            else -> IsleCraftStore.toggleMute()
                        }
                        "tap_mode" -> IsleCraftStore.toggleCenterTapMode()
                        "center_tap" -> {
                            val x = intent.getIntExtra("x", 4)
                            val z = intent.getIntExtra("z", 4)
                            IsleCraftStore.onSpatialIslandTap(x, z)
                        }
                        "tap" -> {
                            val x = intent.getIntExtra("x", 0)
                            val y = intent.getIntExtra("y", IsleCraftStore.uiState.value.selectedLayer)
                            val z = intent.getIntExtra("z", 0)
                            val b = intent.getStringExtra("brush")
                            if (b != null) {
                                IsleCraftStore.setCell(x, y, z, CellType.fromId(b))
                            } else {
                                IsleCraftStore.setLayer(y)
                                IsleCraftStore.tapCell(x, z)
                            }
                        }
                        "undo" -> IsleCraftStore.undo()
                        "redo" -> IsleCraftStore.redo()
                        "clear" -> IsleCraftStore.clearIsland()
                        "autorotate" -> IsleCraftStore.toggleAutoRotate()
                        "export" -> {
                            val subDir = intent.getStringExtra("subdir")?.takeIf { it.isNotBlank() }
                            when (value) {
                                "obj" -> IsleCraftStore.exportArtifact(this@IsleCraftApplication, ExportFormat.OBJ, subDir)
                                "stl" -> IsleCraftStore.exportArtifact(this@IsleCraftApplication, ExportFormat.STL, subDir)
                                "json" -> IsleCraftStore.exportArtifact(this@IsleCraftApplication, ExportFormat.JSON, subDir)
                            }
                        }
                        "import_json" -> {
                            val subDir = intent.getStringExtra("subdir")?.takeIf { it.isNotBlank() }
                            IsleCraftStore.importLatestJson(this@IsleCraftApplication, subDir)
                        }
                        "status" -> {
                            val s = IsleCraftStore.uiState.value
                            val t = IsleCraftStore.telemetryState.value
                            val m = s.buildResult.metrics
                            Log.i(
                                "IsleCraft",
                                String.format(
                                    Locale.US,
                                    "status island=%s style=%s time=%s cells=%d bridges=%d pavilions=%d falls=%d lanterns=%d rules=%d/%d tris=%d cards=%d/8 cutaway=%b muted=%b uploader=%s dirty=%d/7 sdkUploadMs=%.2f e2eMs=%.2f",
                                    s.islandName, s.style.id, s.timeOfDay.id,
                                    m.totalOccupied, m.archBridgeCount, m.evolvedPavilionCount,
                                    m.waterfallCount, m.lanternCount, m.activeRules.size,
                                    EvolutionRule.entries.size,
                                    m.totalTriangles, s.cardStatuses.count { it.completed },
                                    s.cutawayEnabled, s.soundMuted,
                                    t.lastUploaderMode, t.lastDirtyBuckets, t.lastSdkUploadMs, t.lastE2eUpdateMs,
                                ),
                            )
                        }
                    }
                }
            }
        }
        registerReceiver(
            receiver,
            IntentFilter("$packageName.DEBUG_CMD"),
            android.Manifest.permission.DUMP,
            mainHandler,
            RECEIVER_EXPORTED,
        )
        Log.i("IsleCraft", "Debug command receiver registered (debuggable build + DUMP permission only)")
    }
}
