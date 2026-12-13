package com.bykite.islecraft

import android.util.Log
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bykite.islecraft.spatial.IsleDioramaStage
import com.bykite.islecraft.ui.CraftGalleryWindow
import com.bykite.islecraft.ui.LayerBuilderWindow
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.*
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import com.pico.spatial.ui.platform.containers.WindowContainerScope
import com.pico.spatial.ui.platform.resize.ContainerResizeType
import kotlinx.coroutines.delay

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

private const val RESTORED_DIORAMA = "isle_diorama_restored"

@Composable
private fun WindowContainerScope.DioramaContainerContent(containerId: String) {
    val win = IsleWindow.DIORAMA
    win.Track(containerId)
    PicoTheme {
        IsleDioramaStage(Modifier.windowConstraints(win.width.dp, win.height.dp, win.width.dp))
    }
}

fun mainApp(scope: SpatialAppScope) = with(scope) {
    val diorama = IsleWindow.DIORAMA

    // Center launch Volumetric window (inherits Form.Volumetric + 1280x1120x1280 from LaunchActivity metadata)
    DefaultWindowContainer {
        val navigator = LocalSpatialNavigator.current
        DioramaContainerContent(diorama.id)
        LaunchedEffect(Unit) {
            delay(360)
            if (!IsleWindow.BUILDER.mounted) IsleWindow.BUILDER.toggle(navigator)
            delay(260)
            if (!IsleWindow.GALLERY.mounted) IsleWindow.GALLERY.toggle(navigator)
        }
    }

    // Restorable Volumetric stage container if the user closes & reopens it
    WindowContainer(
        id = RESTORED_DIORAMA,
        form = Form.Volumetric,
        defaultSize = WindowContainerSize(
            width = diorama.width.dp,
            height = diorama.height.dp,
            depth = diorama.width.dp,
        ),
        resizeType = ContainerResizeType.ContentSize,
        worldScale = WorldScale.Fixed,
        enableMaterialBackground = false,
        placement = {
            val left = containers.firstOrNull { it.id == IsleWindow.BUILDER.id }
            if (left == null) Placement.none() else Placement.right(left, 18.dp)
        },
    ) {
        DioramaContainerContent(RESTORED_DIORAMA)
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
                when (panel) {
                    IsleWindow.BUILDER -> LayerBuilderWindow(boxSize)
                    IsleWindow.GALLERY -> CraftGalleryWindow(boxSize)
                    IsleWindow.DIORAMA -> error("Diorama uses Volumetric container")
                }
            }
        }
    }
}
