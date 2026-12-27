package mk.ry.redollars.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity

/**
 * Upward scroll / fling left over after the sheet content hit its end.
 *
 * Material3 1.4's ModalBottomSheet hands that leftover to the sheet, which
 * settles back to "Expanded" with the leftover velocity on a spring
 * (MotionScheme.defaultSpatialSpec, damping 0.9). The spring overshoots above
 * the top anchor and M3 then stretches the Surface (verticalScaleUp) while
 * counter-scaling the content (verticalScaleDown): the "jump" seen when a menu
 * is pulled past its end. The sheet can never go higher than Expanded anyway,
 * so swallowing the upward leftover loses nothing; downward leftovers (drag
 * down from the top to close) still reach the sheet.
 */
internal object SheetEndOverscrollGuard : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (available.y < 0f) Offset(0f, available.y) else Offset.Zero

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (available.y < 0f) Velocity(0f, available.y) else Velocity.Zero
}

/** [ModalBottomSheet] without the overscroll stretch/jump. Content is a Column; make tall content scrollable. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StableModalBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = LocalGlassEnabled.current
    val shape = if (glass) RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
        else BottomSheetDefaults.ExpandedShape
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        modifier = if (glass) Modifier.popupGlass(shape) else Modifier,
        shape = shape,
        containerColor = if (glass) Color.Transparent else BottomSheetDefaults.ContainerColor,
    ) {
        Column(Modifier.fillMaxWidth().nestedScroll(SheetEndOverscrollGuard)) {
            content()
        }
    }
}
