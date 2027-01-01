package com.hippo.ehviewer.ui.reader

import android.graphics.drawable.Animatable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import coil3.BitmapImage
import coil3.DrawableImage
import coil3.compose.AsyncImagePainter
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.SubcomposeAsyncImageContent
import com.ehviewer.core.i18n.R
import com.ehviewer.core.ui.util.thenIf
import com.ehviewer.core.util.unreachable
import com.google.accompanist.drawablepainter.DrawablePainter
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.collectAsState
import com.hippo.ehviewer.gallery.Page
import com.hippo.ehviewer.gallery.PageLoader
import com.hippo.ehviewer.gallery.PageStatus
import com.hippo.ehviewer.gallery.progressObserved
import com.hippo.ehviewer.gallery.statusObserved
import com.hippo.ehviewer.image.Image
import com.hippo.ehviewer.util.AdsPlaceholderFile
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import me.saket.telephoto.zoomable.ZoomableState

@Composable
fun PagerItem(
    page: Page,
    pageLoader: PageLoader,
    contentScale: ContentScale,
    modifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
    zoomableState: ZoomableState? = null,
    viewportCoordinates: () -> LayoutCoordinates? = { null },
    anchor: Int = page.index,
) {
    LaunchedEffect(pageLoader, page.index) {
        pageLoader.request(page.index, anchor)
        // In case page loader restart
        page.statusFlow.drop(1).collect {
            if (page.statusFlow.value == PageStatus.Queued) {
                pageLoader.request(page.index, anchor)
            }
        }
    }
    DisposableEffect(pageLoader, page.index) {
        onDispose {
            pageLoader.cancelRequest(page.index)
        }
    }
    val defaultError = stringResource(id = R.string.decode_image_error)
    val state = page.statusObserved
    // A failed page keeps its error/retry UI, but still retries on its own
    // with growing delays (capped after AUTO_RETRY_DELAYS_MS) so a transient
    // H@H failure recovers without looping forever on a dead node.
    var autoRetries by remember(pageLoader, page.index) { mutableIntStateOf(0) }
    LaunchedEffect(state) {
        when (state) {
            is PageStatus.Error -> {
                if (autoRetries < AUTO_RETRY_DELAYS_MS.size) {
                    delay(AUTO_RETRY_DELAYS_MS[autoRetries])
                    autoRetries++
                    if (page.statusFlow.value is PageStatus.Error) {
                        pageLoader.retryPage(page.index)
                    }
                }
            }

            is PageStatus.Ready -> autoRetries = 0
            else -> Unit
        }
    }
    when (state) {
        is PageStatus.Queued, is PageStatus.Loading -> {
            Box(
                modifier = modifier.fillMaxWidth().aspectRatio(PAGER_DEFAULT_ASPECT),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = state is PageStatus.Loading,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "progressState",
                ) { determinate ->
                    val animatedProgress by animateFloatAsState(
                        targetValue = state.progressObserved,
                        animationSpec = WavyProgressIndicatorDefaults.ProgressAnimationSpec,
                        label = "progress",
                    )
                    if (determinate) {
                        CircularWavyProgressIndicator(progress = { animatedProgress })
                    } else {
                        CircularWavyProgressIndicator()
                    }
                }
            }
        }
        is PageStatus.Ready -> {
            val image = state.image
            var painter by remember(image) { mutableStateOf<Painter?>(null) }
            var imageCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
            LaunchedEffect(image) {
                if (image.pin()) {
                    painter = image.toPainter(
                        graphicsScale = {
                            zoomableState?.contentTransformation?.scale?.scaleX ?: 1f
                        },
                        visibleContentRect = { painterSize ->
                            val imageCoords = imageCoordinates
                            val viewportCoords = viewportCoordinates()
                            if (imageCoords == null || viewportCoords == null) {
                                Rect.Zero
                            } else {
                                val visInImage = imageCoords.localBoundingBoxOf(viewportCoords, clipBounds = true)
                                val offsetX = (imageCoords.size.width - painterSize.width) / 2f
                                val offsetY = (imageCoords.size.height - painterSize.height) / 2f
                                Rect(
                                    visInImage.left - offsetX,
                                    visInImage.top - offsetY,
                                    visInImage.right - offsetX,
                                    visInImage.bottom - offsetY,
                                )
                            }
                        },
                    )
                    try {
                        awaitCancellation()
                    } finally {
                        if (image.unpin()) {
                            pageLoader.notifyPageReleased(page.index, image)
                        }
                    }
                } else {
                    pageLoader.request(page.index, anchor)
                }
            }
            painter?.let { painter ->
                val drawable = (painter as? DrawablePainter)?.drawable
                val grayScale by Settings.grayScale.collectAsState()
                val invert by Settings.invertedColors.collectAsState()
                Image(
                    // DrawablePainter <: RememberObserver
                    painter = remember(painter) { painter },
                    contentDescription = null,
                    modifier = Modifier.thenIf(drawable is Animatable) {
                        onVisibilityChanged(minDurationMs = 33, minFractionVisible = 0.5f) {
                            drawable?.setVisible(it, false)
                        }
                    }.then(contentModifier).fillMaxSize().onGloballyPositioned { imageCoordinates = it },
                    contentScale = contentScale,
                    colorFilter = when {
                        grayScale && invert -> grayScaleAndInvertFilter
                        grayScale -> grayScaleFilter
                        invert -> invertFilter
                        else -> null
                    },
                )
            } ?: Spacer(modifier = modifier.fillMaxWidth().aspectRatio(PAGER_DEFAULT_ASPECT))
        }
        is PageStatus.Blocked -> {
            AdsPlaceholder(
                modifier = modifier.fillMaxSize(),
                contentScale = if (contentScale == ContentScale.Inside) ContentScale.Fit else contentScale,
            )
        }
        is PageStatus.Error -> {
            Box(modifier = modifier.fillMaxWidth().aspectRatio(PAGER_DEFAULT_ASPECT)) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = state.message ?: defaultError,
                        modifier = Modifier.padding(8.dp),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (autoRetries >= AUTO_RETRY_DELAYS_MS.size && state.isNodeError) {
                        Text(
                            text = stringResource(id = R.string.reader_node_unavailable_hint),
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Button(
                        onClick = {
                            autoRetries = 0
                            pageLoader.retryPage(page.index)
                        },
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.padding(8.dp),
                    ) {
                        Text(text = stringResource(id = R.string.action_retry))
                    }
                }
            }
        }
    }
}

private fun Image.toPainter(
    graphicsScale: () -> Float,
    visibleContentRect: (Size) -> Rect,
) = when {
    region != null -> TiledPainter(region, graphicsScale, visibleContentRect)
    else -> when (val image = innerImage) {
        is BitmapImage -> BitmapPainter(image.bitmap, intrinsicSize.toSize())
        is DrawableImage -> DrawablePainter(image.drawable)
        else -> unreachable()
    }
}

const val PAGER_DEFAULT_ASPECT = 1 / 1.4125f

private val AUTO_RETRY_DELAYS_MS = longArrayOf(5_000, 10_000, 20_000, 30_000)

private val invertMatrix = ColorMatrix(
    floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f,
    ),
)
private val grayScaleMatrix = ColorMatrix().apply { setToSaturation(0f) }
private val grayScaleAndInvertMatrix = ColorMatrix().also { mtx ->
    mtx.setToSaturation(0f)
    mtx *= invertMatrix
}

private val grayScaleFilter = ColorFilter.colorMatrix(grayScaleMatrix)
private val invertFilter = ColorFilter.colorMatrix(invertMatrix)
private val grayScaleAndInvertFilter = ColorFilter.colorMatrix(grayScaleAndInvertMatrix)

@Composable
fun AdsPlaceholder(
    modifier: Modifier = Modifier,
    contentScale: ContentScale,
) = SubcomposeAsyncImage(
    model = AdsPlaceholderFile,
    contentDescription = null,
    modifier = modifier,
    contentScale = contentScale,
) {
    val placeholderState by painter.state.collectAsState()
    if (placeholderState is AsyncImagePainter.State.Success) {
        SubcomposeAsyncImageContent()
    } else {
        Box(
            modifier = Modifier.fillMaxWidth().aspectRatio(PAGER_DEFAULT_ASPECT),
            contentAlignment = Alignment.Center,
        ) {
            if (placeholderState is AsyncImagePainter.State.Error) {
                Text(text = stringResource(id = R.string.blocked_image))
            }
        }
    }
}
