package com.bykite.islecraft

import android.app.Activity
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
import android.util.Log
import com.bykite.islecraft.audio.IsleSoundEngine
import com.bykite.islecraft.islecore.*
import com.bykite.islecraft.perf.IsleFrameMonitor
import com.bykite.islecraft.spatial.IsleProceduralTextures
import com.pico.spatial.ui.foundation.dsl.launch
import java.util.Locale

class IsleCraftApplication : Application() {
    private var startedActivities = 0

    override fun onCreate() {
        super.onCreate()
        Log.i("IsleCraft", "IsleCraftApplication onCreate: booting PICO Spatial app V1.1.0")
        IsleCraftStore.initStorage(this)
        IsleProceduralTextures.prewarmAsync(IsleStyle.JIANGNAN)
        IsleSoundEngine.warmUp()
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: Activity) {
                    if (startedActivities == 0) {
                        IsleFrameMonitor.start()
                    }
                    startedActivities++
                }

                override fun onActivityStopped(activity: Activity) {
                    startedActivities = (startedActivities - 1).coerceAtLeast(0)
                    if (startedActivities == 0) {
                        IsleFrameMonitor.stop()
                        IsleCraftStore.stopTimelapseIfRunning()
                        IsleSoundEngine.release()
                    }
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
                override fun onActivityResumed(activity: Activity) {}
                override fun onActivityPaused(activity: Activity) {}
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
                override fun onActivityDestroyed(activity: Activity) {}
            },
        )
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            registerDebugCommandReceiver()
        }
        launch(::mainApp)
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            IsleFrameMonitor.stop()
            IsleCraftStore.stopTimelapseIfRunning()
            IsleSoundEngine.release()
        }
    }

    override fun onTerminate() {
        IsleFrameMonitor.stop()
        IsleCraftStore.stopTimelapseIfRunning()
        IsleSoundEngine.release()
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
            IntentFilter("com.bykite.islecraft.DEBUG_CMD"),
            android.Manifest.permission.DUMP,
            mainHandler,
            RECEIVER_EXPORTED,
        )
        Log.i("IsleCraft", "Debug command receiver registered (debuggable build + DUMP permission only)")
    }
}
