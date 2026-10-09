package app.squitter.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.squitter.domain.Aircraft
import app.squitter.ui.map.AircraftMap
import app.squitter.ui.map.MapFrameInput
import app.squitter.ui.theme.SquitterColors

@Composable
fun SquitterScreen(viewModel: SquitterViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    var sheetHeightPx by remember { mutableStateOf(0) }

    LifecycleResumeEffect(viewModel) {
        viewModel.onForegroundChanged(true)
        onPauseOrDispose { viewModel.onForegroundChanged(false) }
    }

    BackHandler(enabled = state.search.active || state.selectedHex != null) {
        if (state.search.active) viewModel.onSearchActiveChanged(false) else viewModel.select(null)
    }

    val selected = state.selected
    // The map reads state through this lambda on every frame instead of recomposing.
    val frameInput = remember(viewModel) { { viewModel.state.value.toFrameInput() } }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AircraftMap(
            initialCamera = viewModel.initialCamera,
            frameInput = frameInput,
            onAircraftTapped = viewModel::select,
            onViewportChanged = viewModel::onViewportChanged,
            onUserMovedMap = { viewModel.setFollowing(false) },
            bottomPadding = with(density) { (if (selected != null) sheetHeightPx else 0).toDp() },
            modifier = Modifier.fillMaxSize(),
        )

        Column(
            Modifier
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .fillMaxWidth(),
        ) {
            SearchPill(count = state.aircraft.size, onClick = { viewModel.onSearchActiveChanged(true) })
            if (state.emergencies.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                EmergencyStrip(state.emergencies, onClick = viewModel::focusOn)
            }
            val notice = state.status.error
                ?: if (state.status.areaTruncated) "Zoom in to see all traffic in view" else null
            AnimatedVisibility(notice != null, enter = fadeIn(), exit = fadeOut()) {
                Row(Modifier.padding(top = 8.dp)) {
                    Notice(notice.orEmpty(), isError = state.status.error != null)
                }
            }
        }

        // Data attribution (required by the providers) sits bottom-left, above the sheet.
        state.status.attribution?.let { attribution ->
            Text(
                attribution,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .then(if (selected == null) Modifier.navigationBarsPadding() else Modifier)
                    .padding(start = 10.dp, bottom = with(density) { (if (selected != null) sheetHeightPx else 0).toDp() } + 10.dp),
            )
        }

        AnimatedVisibility(
            visible = selected != null,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            // Keep showing the last aircraft while the sheet animates out.
            var last by remember { mutableStateOf<Aircraft?>(null) }
            if (selected != null) last = selected
            last?.let { ac ->
                DetailSheet(
                    aircraft = ac,
                    photo = state.photo,
                    inView = state.selectedInView,
                    following = state.following,
                    onFollowChanged = viewModel::setFollowing,
                    onClose = { viewModel.select(null) },
                    modifier = Modifier.onSizeChanged { sheetHeightPx = it.height },
                )
            }
        }

        if (state.search.active) {
            SearchOverlay(
                state = state.search,
                onQueryChanged = viewModel::onSearchQueryChanged,
                onResultChosen = viewModel::onSearchResultChosen,
                onClose = { viewModel.onSearchActiveChanged(false) },
            )
        }
    }
}

private fun UiState.toFrameInput() = MapFrameInput(
    // A selected aircraft found by search may not be in the area snapshot yet.
    aircraft = selected?.takeIf { it.hex !in aircraft }?.let { aircraft.values + it } ?: aircraft.values,
    selectedHex = selectedHex,
    following = following,
)

@Composable
private fun SearchPill(count: Int, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) {
        Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text(
                "Search flight, reg or hex",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            if (count > 0) {
                Text(
                    "$count",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(4.dp))
                Text("aircraft", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun EmergencyStrip(emergencies: List<Aircraft>, onClick: (Aircraft) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        emergencies.forEach { ac ->
            Row(
                Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(SquitterColors.Emergency)
                    .clickable { onClick(ac) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onError, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    listOfNotNull(ac.squawk, Format.title(ac), ac.emergency?.label).joinToString(" · "),
                    color = MaterialTheme.colorScheme.onError,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun Notice(text: String, isError: Boolean) {
    Row(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(8.dp).clip(CircleShape)
                .background(if (isError) SquitterColors.Emergency else SquitterColors.Accent),
        )
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
