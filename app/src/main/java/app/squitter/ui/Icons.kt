package app.squitter.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** A few icons the small material-icons-core set lacks. */
object AppIcons {
    val Layers: ImageVector by lazy {
        ImageVector.Builder("Layers", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.White)) {
                moveTo(12f, 3f); lineTo(22f, 9f); lineTo(12f, 15f); lineTo(2f, 9f); close()
                moveTo(4.6f, 12.6f); lineTo(12f, 17f); lineTo(19.4f, 12.6f); lineTo(22f, 14.2f); lineTo(12f, 20.2f); lineTo(2f, 14.2f); close()
            }
        }.build()
    }

    val Filter: ImageVector by lazy {
        ImageVector.Builder("Filter", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.White)) {
                moveTo(3f, 4f); lineTo(21f, 4f); lineTo(14f, 12.5f); lineTo(14f, 19f); lineTo(10f, 21f); lineTo(10f, 12.5f); close()
            }
        }.build()
    }

    val Pause: ImageVector by lazy {
        ImageVector.Builder("Pause", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.White)) {
                moveTo(6f, 5f); lineTo(10f, 5f); lineTo(10f, 19f); lineTo(6f, 19f); close()
                moveTo(14f, 5f); lineTo(18f, 5f); lineTo(18f, 19f); lineTo(14f, 19f); close()
            }
        }.build()
    }
}
