package com.bykite.islecraft

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.bykite.islecraft.islecore.CellType
import com.bykite.islecraft.islecore.IslePresets
import com.bykite.islecraft.islecore.IsleStyle
import com.bykite.islecraft.islecore.TimeOfDay
import com.pico.spatial.ui.foundation.dsl.launch

class IsleCraftApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Log.i("IsleCraft", "IsleCraftApplication onCreate: booting PICO Spatial app")
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            registerDebugCommandReceiver()
        }
        launch(::mainApp)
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
                            val m = s.buildResult.metrics
                            Log.i(
                                "IsleCraft",
                                "status island=${s.islandName} style=${s.style.id} time=${s.timeOfDay.id} " +
                                    "cells=${m.totalOccupied} bridges=${m.archBridgeCount} pavilions=${m.evolvedPavilionCount} " +
                                    "lanterns=${m.lanternCount} tris=${m.totalTriangles} cards=${s.cardStatuses.count { it.completed }}/8",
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
