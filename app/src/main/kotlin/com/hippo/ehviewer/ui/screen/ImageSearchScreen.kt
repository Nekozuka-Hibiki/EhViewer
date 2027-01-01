package com.hippo.ehviewer.ui.screen

import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ehviewer.core.i18n.R
import com.ehviewer.core.ui.util.snackBarPadding
import com.ehviewer.core.util.launch
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.data.ListUrlBuilder
import com.hippo.ehviewer.client.data.ListUrlBuilder.Companion.MODE_IMAGE_SEARCH
import com.hippo.ehviewer.ui.Screen
import com.hippo.ehviewer.ui.main.ImageSearch
import com.hippo.ehviewer.ui.main.NavigationIcon
import com.hippo.ehviewer.util.displayString
import com.hippo.ehviewer.util.pickVisualMedia
import com.hippo.ehviewer.util.prepareImageSearchUpload
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlinx.coroutines.CancellationException
import moe.tarsin.navigate
import moe.tarsin.snackbar

@Destination<RootGraph>
@Composable
fun AnimatedVisibilityScope.ImageSearchScreen(navigator: DestinationsNavigator) = Screen(navigator) {
    val selectImageFirst = stringResource(R.string.select_image_first)
    val marginH = dimensionResource(id = com.hippo.ehviewer.R.dimen.gallery_list_margin_h)
    val marginV = dimensionResource(id = com.hippo.ehviewer.R.dimen.gallery_list_margin_v)
    var imageUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var searching by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.image_search)) },
                navigationIcon = { NavigationIcon() },
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    val uri = imageUri
                    when {
                        uri == null -> launch { snackbar(selectImageFirst) }
                        searching -> Unit
                        else -> {
                            searching = true
                            launch {
                                val resultUrl = try {
                                    EhEngine.imageSearch(prepareImageSearchUpload(uri))
                                } catch (e: CancellationException) {
                                    searching = false
                                    throw e
                                } catch (e: Exception) {
                                    searching = false
                                    snackbar(e.displayString())
                                    return@launch
                                }
                                searching = false
                                navigate(
                                    ListUrlBuilder(
                                        mode = MODE_IMAGE_SEARCH,
                                        imageUrl = resultUrl,
                                    ).asDst(),
                                )
                            }
                        }
                    }
                },
                modifier = Modifier.snackBarPadding(),
            ) {
                if (searching) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                } else {
                    Icon(imageVector = Icons.Default.Search, contentDescription = stringResource(R.string.image_search))
                }
            }
        },
    ) { contentPadding ->
        ElevatedCard(
            modifier = Modifier.padding(
                paddingValues = contentPadding + PaddingValues(marginH, marginV),
            ).padding(
                vertical = dimensionResource(id = com.hippo.ehviewer.R.dimen.search_layout_margin_v),
            ),
        ) {
            Column(
                modifier = Modifier.padding(
                    horizontal = dimensionResource(id = com.hippo.ehviewer.R.dimen.search_category_padding_h),
                    vertical = dimensionResource(id = com.hippo.ehviewer.R.dimen.search_category_padding_v),
                ).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(id = R.string.search_image),
                    modifier = Modifier.height(dimensionResource(id = com.hippo.ehviewer.R.dimen.search_category_title_height)),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                )
                ImageSearch(
                    image = imageUri,
                    onSelectImage = {
                        launch { pickVisualMedia(ImageOnly)?.let { imageUri = it } }
                    },
                )
            }
        }
    }
}
