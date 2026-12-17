package com.bykite.islecraft

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bykite.islecraft.spatial.IsleDioramaStage
import com.bykite.islecraft.ui.CraftGalleryWindow
import com.bykite.islecraft.ui.GardenPalette
import com.bykite.islecraft.ui.GardenText
import com.bykite.islecraft.ui.LayerBuilderWindow
import com.bykite.islecraft.ui.PanelShape
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.*
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import com.pico.spatial.ui.platform.containers.WindowContainerScope
import com.pico.spatial.ui.platform.resize.ContainerResizeType

internal enum class IsleWindow(
    val id: String,
    val titleZh: String,
    val width: Int,
    val height: Int,
) {
    DIORAMA("isle_diorama", "浮岛舞台", 1280, 1120),
    BUILDER("isle_builder", "建造蓝图", 600, 860),
    GALLERY("isle_gallery", "营造风物", 560, 860);

    var mountedId by mutableStateOf<String?>(null)
        private set

    val mounted: Boolean get() = mountedId != null

    @Composable
    fun Track(containerId: String = id) {
        DisposableEffect(containerId) {
            mountedId = containerId
            onDispose { if (mountedId == containerId) mountedId = null }
        }
    }

    fun toggle(navigator: SpatialNavigator) {
        try {
            val open = mountedId
            if (open != null) {
                navigator.closeWindowContainer(open)
            } else {
                navigator.openWindowContainer(if (this == DIORAMA) RESTORED_DIORAMA else id)
            }
        } catch (e: RuntimeException) {
            Log.e("IsleCraft", "Window toggle failed: $id", e)
        }
    }
}

private const val STAGE_DEPTH_DP = 1664
private const val RESTORED_DIORAMA = "isle_diorama_restored"

@Composable
private fun IsleCraftApplication.WhenReady(modifier: Modifier, content: @Composable () -> Unit) {
    var ready by remember { mutableStateOf(readyForWindow()) }
    if (ready) {
        content()
    } else {
        // A closed window cancels its own wait. No activity or surface is retained.
        LaunchedEffect(Unit) {
            awaitWindow()
            ready = true
        }
        Box(modifier, contentAlignment = Alignment.Center) {
            GardenText(
                "浮岛筑境 · 正在准备水乡", color = GardenPalette.amber, size = 20.sp,
                modifier = Modifier.background(GardenPalette.panelBg, PanelShape).padding(20.dp),
            )
        }
    }
}

@Composable
private fun WindowContainerScope.DioramaContainerContent(containerId: String, app: IsleCraftApplication) {
    val win = IsleWindow.DIORAMA
    win.Track(containerId)
    PicoTheme {
        val size = Modifier.windowConstraints(win.width.dp, win.height.dp, STAGE_DEPTH_DP.dp)
        app.WhenReady(size) { IsleDioramaStage(size) }
    }
}

fun IsleCraftApplication.mainApp(scope: SpatialAppScope) = with(scope) {
    val diorama = IsleWindow.DIORAMA

    // Center launch Volumetric window (inherits Form.Volumetric + 1280x1120x1664 from LaunchActivity metadata)
    DefaultWindowContainer {
        DioramaContainerContent(diorama.id, this@mainApp)
    }

    // Restorable Volumetric stage container if the user closes & reopens it
    WindowContainer(
        id = RESTORED_DIORAMA,
        form = Form.Volumetric,
        defaultSize = WindowContainerSize(
            width = diorama.width.dp,
            height = diorama.height.dp,
            depth = STAGE_DEPTH_DP.dp,
        ),
        resizeType = ContainerResizeType.ContentSize,
        worldScale = WorldScale.Fixed,
        enableMaterialBackground = false,
        placement = {
            val left = containers.firstOrNull { it.id == IsleWindow.BUILDER.id }
            if (left == null) Placement.none() else Placement.right(left, 18.dp)
        },
    ) {
        DioramaContainerContent(RESTORED_DIORAMA, this@mainApp)
    }

    // Left Planar window (10x10x6 layered blueprint builder) & Right Planar window (Presets / Poetic Cards / Export)
    for (panel in listOf(IsleWindow.BUILDER, IsleWindow.GALLERY)) {
        WindowContainer(
            id = panel.id,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = panel.width.dp, height = panel.height.dp),
            resizeType = ContainerResizeType.ContentSize,
            worldScale = WorldScale.Dynamic,
            enableMaterialBackground = false,
            placement = {
                val anchor = containers.firstOrNull { it.id == diorama.id || it.id == RESTORED_DIORAMA }
                    ?: containers.firstOrNull { it.id != panel.id }
                when {
                    anchor == null -> Placement.none()
                    panel == IsleWindow.BUILDER -> Placement.left(anchor, 18.dp)
                    else -> Placement.right(anchor, 18.dp)
                }
            },
        ) {
            panel.Track()
            PicoTheme {
                val boxSize = Modifier.windowConstraints(width = panel.width.dp, height = panel.height.dp)
                this@mainApp.WhenReady(boxSize) {
                    when (panel) {
                        IsleWindow.BUILDER -> LayerBuilderWindow(boxSize)
                        IsleWindow.GALLERY -> CraftGalleryWindow(boxSize)
                        IsleWindow.DIORAMA -> error("Diorama uses Volumetric container")
                    }
                }
            }
        }
    }
}
