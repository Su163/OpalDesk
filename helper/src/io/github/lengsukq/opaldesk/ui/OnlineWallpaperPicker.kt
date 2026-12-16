package io.github.lengsukq.opaldesk.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes
import io.github.lengsukq.opaldesk.ui.packStringResource as text
import io.github.lengsukq.opaldesk.wallpaper.OnlineWallpaper
import io.github.lengsukq.opaldesk.wallpaper.OnlineWallpaperStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Browsing doesn't mutate settings. The caller commits the verified local file to its own slot. */
@Composable
internal fun OnlineWallpaperPicker(onDismiss: () -> Unit, onPicked: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { OnlineWallpaperStore(context) }
    val prefs = remember(context) { context.getSharedPreferences("online-wallpaper", Context.MODE_PRIVATE) }
    var route by remember { mutableStateOf(prefs.getString("route", null) ?: GitHubDownloadRoutes.DIRECT) }
    var detail by remember { mutableStateOf<OnlineWallpaper?>(null) }
    var routesOpen by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf<Job?>(null) }
    fun back() {
        when {
            downloading != null -> {
                downloading?.cancel()
                downloading = null
            }
            routesOpen -> routesOpen = false
            detail != null -> detail = null
            else -> onDismiss()
        }
    }

    OpalPortalDialog("online-wallpapers", onDismissRequest = ::back) {
        val routeValid = GitHubDownloadRoutes.wallpaperRoutes.any { it.id == route }
        val active = if (routeValid) route else GitHubDownloadRoutes.DIRECT
        val downloaded by produceState(emptySet<OnlineWallpaper>(), store, detail) { value = store.downloaded() }
        val scroll = rememberLazyGridState()
        val panel = RoundedCornerShape(24.dp)
        Box(
            Modifier.fillMaxSize().background(OpalPalette.ScrimColor)
                .pointerInput(Unit) { detectTapGestures { } }.padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.sizeIn(maxWidth = 780.dp, maxHeight = 610.dp).fillMaxSize()
                    .clip(panel).background(OpalPalette.SolidPopoverFill)
                    .border(1.dp, OpalPalette.BorderHairline, panel).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val selected = detail
                GalleryHeader(
                    selected, active, downloading != null, ::back,
                    onRoute = { routesOpen = !routesOpen },
                )
                if (!routeValid) OpalText(text(R.string.online_wallpaper_route_changed), fontSize = 12.sp)
                if (routesOpen) WallpaperRoutePicker(
                    routeId = active,
                    onSelect = {
                        if (GitHubDownloadRoutes.wallpaperRoutes.any { item -> item.id == it }) {
                            route = it
                            prefs.edit().putString("route", it).apply()
                            routesOpen = false
                        }
                    },
                )
                if (selected == null) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(142.dp), state = scroll, modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(OnlineWallpaper.entries, key = { it.id }) { item ->
                            val card = Modifier.fillMaxWidth().aspectRatio(1.55f).clip(RoundedCornerShape(14.dp))
                                .desktopMotionClick { detail = item; routesOpen = false }
                            GalleryPreview(store, item, active, item in downloaded, card, showCaption = true)
                        }
                    }
                    OpalText(text(R.string.online_wallpaper_note), color = OpalPalette.TextSecondary, fontSize = 12.sp)
                } else {
                    GalleryDetail(
                        store, selected, active, selected in downloaded, downloading != null,
                        onJob = { downloading = it }, onPicked = onPicked,
                    )
                }
            }
        }
    }
}

@Composable
private fun GalleryHeader(
    item: OnlineWallpaper?, route: String, busy: Boolean, onBack: () -> Unit, onRoute: () -> Unit,
) {
    val routeLabel = if (route == GitHubDownloadRoutes.DIRECT) R.string.online_wallpaper_direct else R.string.online_wallpaper_proxy
    val exit = when {
        busy -> R.string.online_wallpaper_cancel
        item != null -> R.string.online_wallpaper_back
        else -> R.string.online_wallpaper_close
    }
    Row(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OpalText(
            text(item?.title ?: R.string.online_wallpaper_gallery),
            Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
        )
        if (!busy) OpalButton(text(R.string.online_wallpaper_route, text(routeLabel)), onRoute, filled = false, compact = true)
        OpalButton(text(exit), onBack, Modifier.heightIn(min = 40.dp), filled = false, compact = true)
    }
}

@Composable
private fun ColumnScope.GalleryDetail(
    store: OnlineWallpaperStore,
    item: OnlineWallpaper,
    route: String,
    saved: Boolean,
    busy: Boolean,
    onJob: (Job?) -> Unit,
    onPicked: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val deliver by rememberUpdatedState(onPicked)
    var error by remember(item, route) { mutableIntStateOf(0) }
    val original = item.original
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val preview = Modifier.widthIn(max = 500.dp).fillMaxWidth()
            .aspectRatio(original.width.toFloat() / original.height).clip(RoundedCornerShape(16.dp))
        GalleryPreview(store, item, route, saved, preview, showCaption = false)
        OpalText(
            text(R.string.online_wallpaper_pixels, original.width, original.height, original.bytes / 1_000_000.0),
            fontWeight = FontWeight.Medium,
        )
        OpalText(item.credit + " · " + text(R.string.online_wallpaper_license), color = OpalPalette.TextSecondary, fontSize = 13.sp)
        OpalText(
            text(R.string.online_wallpaper_source),
            modifier = Modifier.desktopMotionClick {
                try {
                    uriHandler.openUri(item.source)
                } catch (_: RuntimeException) {
                    error = R.string.online_wallpaper_unsuitable
                }
            }.padding(10.dp),
            color = OpalPalette.AccentBlue,
        )
    }
    if (error != 0) OpalText(text(error), color = OpalPalette.AccentDanger, fontSize = 12.sp)
    val action = when {
        busy -> R.string.online_wallpaper_downloading
        saved -> R.string.online_wallpaper_use
        else -> R.string.online_wallpaper_download
    }
    OpalButton(text(action), onClick = {
        if (!busy) {
            error = 0
            onJob(scope.launch {
                val path = store.select(item, route)
                ensureActive()
                onJob(null)
                if (path != null) deliver(path) else error = R.string.online_wallpaper_error
            })
        }
    }, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp), enabled = !busy)
}

@Composable
private fun GalleryPreview(
    store: OnlineWallpaperStore,
    item: OnlineWallpaper,
    route: String,
    saved: Boolean,
    modifier: Modifier,
    showCaption: Boolean,
) {
    var retry by remember(item) { mutableIntStateOf(0) }
    var loaded by remember(item, route, retry) { mutableStateOf(false) }
    var bitmap by remember(item, route, retry) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(item, route, retry) {
        bitmap = store.preview(item, route)?.asImageBitmap()
        loaded = true
    }
    Box(modifier.background(OpalPalette.ChipFill), contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image != null) {
            Image(image, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        } else if (loaded) {
            OpalText(
                text(R.string.online_wallpaper_retry), Modifier.desktopMotionClick { retry++ }.padding(8.dp),
                color = OpalPalette.AccentBlue, fontSize = 13.sp,
            )
        } else {
            OpalText(text(R.string.online_wallpaper_loading), color = OpalPalette.TextMuted, fontSize = 12.sp)
        }
        if (showCaption) {
            val gradient = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .68f)))
            OpalText(
                text(item.title),
                Modifier.align(Alignment.BottomStart).fillMaxWidth().background(gradient)
                    .padding(start = 10.dp, top = 16.dp, bottom = 8.dp, end = 8.dp),
                color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            )
        }
        if (saved) OpalText(
            text(R.string.online_wallpaper_downloaded),
            Modifier.align(Alignment.TopEnd).padding(6.dp).background(Color.Black.copy(alpha = .62f), OpalShapes.capsule)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium,
        )
    }
}
