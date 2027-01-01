package com.hippo.ehviewer.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.ehviewer.core.i18n.R
import com.ehviewer.core.network.EhCookieStore
import com.ehviewer.core.util.launch
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.asMutableState
import com.hippo.ehviewer.client.EhTagDatabase
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.SiteAccess
import com.hippo.ehviewer.collectAsState
import com.hippo.ehviewer.siteAccessEvents
import com.hippo.ehviewer.ui.Screen
import com.hippo.ehviewer.ui.destinations.FilterScreenDestination
import com.hippo.ehviewer.ui.destinations.MyTagsScreenDestination
import com.hippo.ehviewer.ui.destinations.UConfigScreenDestination
import com.hippo.ehviewer.ui.login.awaitGuestSignInConfirmation
import com.hippo.ehviewer.ui.login.returnToSignIn
import com.hippo.ehviewer.ui.login.signOutSession
import com.hippo.ehviewer.ui.main.NavigationIcon
import com.hippo.ehviewer.ui.tools.awaitSelectItem
import com.hippo.ehviewer.ui.tools.awaitSelectTime
import com.hippo.ehviewer.ui.tools.dialog
import com.hippo.ehviewer.util.CookieLogin
import com.hippo.ehviewer.util.copyTextToClipboard
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlin.coroutines.resume
import kotlinx.datetime.LocalTime
import moe.tarsin.navigate
import moe.tarsin.launchSnackbar

private const val COMMENT_THRESHOLD_DISABLED = -101

@Destination<RootGraph>
@Composable
fun AnimatedVisibilityScope.EhScreen(navigator: DestinationsNavigator) = Screen(navigator) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val hasSignedIn by Settings.hasSignedIn.collectAsState()
    val siteDenied = stringResource(R.string.settings_eh_gallery_site_denied)
    LaunchedEffect(Unit) {
        siteAccessEvents.collect { (site, access) ->
            if (site == EhUrl.SITE_EX && (access == SiteAccess.AccessDenied || access == SiteAccess.AuthenticationRequired)) {
                launchSnackbar(siteDenied)
            }
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.settings_eh)) },
                navigationIcon = { NavigationIcon() },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { paddingValues ->
        val copiedToClipboard = stringResource(id = R.string.copied_to_clipboard)
        Column(
            modifier = Modifier
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .verticalScroll(rememberScrollState())
                .padding(paddingValues),
        ) {
            SettingsSection(stringResource(id = R.string.settings_section_account))
            if (hasSignedIn) {
                val displayName by Settings.displayName.collectAsState()
                Preference(
                    title = stringResource(id = R.string.account_name),
                    summary = displayName,
                ) {
                    launch {
                        val cookies = EhCookieStore.getIdentityCookies()
                        val cookieText = cookies.joinToString("\n") { (k, v) -> "$k: $v" }
                        val hasIgneous = cookies.last().second != null
                        dialog { cont ->
                            val clearIgneousButton: (@Composable () -> Unit)? = if (hasIgneous) {
                                {
                                    TextButton(
                                        onClick = {
                                            launch { EhCookieStore.clearIgneous() }
                                            cont.cancel()
                                        },
                                        shapes = ButtonDefaults.shapes(),
                                    ) {
                                        Text(text = stringResource(id = R.string.settings_eh_clear_igneous))
                                    }
                                }
                            } else {
                                null
                            }
                            AlertDialog(
                                onDismissRequest = { cont.cancel() },
                                confirmButton = {
                                    TextButton(onClick = { cont.resume(Unit) }, shapes = ButtonDefaults.shapes()) {
                                        Text(text = stringResource(id = R.string.settings_eh_sign_out))
                                    }
                                },
                                dismissButton = clearIgneousButton,
                                text = {
                                    Column {
                                        val warning = stringResource(id = R.string.settings_eh_identity_cookies_signed)
                                        val state = rememberTextFieldState(cookieText)
                                        Text(text = AnnotatedString.fromHtml(warning))
                                        Spacer(modifier = Modifier.size(dimensionResource(id = com.hippo.ehviewer.R.dimen.keyline_margin)))
                                        OutlinedTextField(
                                            state = state,
                                            readOnly = true,
                                            trailingIcon = {
                                                IconButton(
                                                    onClick = {
                                                        val formatted = CookieLogin.format(cookies)
                                                        if (formatted.isNotEmpty()) {
                                                            copyTextToClipboard(formatted, true)
                                                            launchSnackbar(copiedToClipboard)
                                                        }
                                                        cont.cancel()
                                                    },
                                                    shapes = IconButtonDefaults.shapes(),
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.ContentCopy,
                                                        contentDescription = stringResource(id = R.string.settings_eh_copy_cookies),
                                                    )
                                                }
                                            },
                                        )
                                    }
                                },
                                properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
                            )
                        }
                        signOutSession()
                    }
                }
                val gallerySite = Settings.gallerySite.asMutableState()
                SimpleMenuPreferenceInt(
                    title = stringResource(id = R.string.settings_eh_gallery_site),
                    entry = com.hippo.ehviewer.R.array.gallery_site_entries,
                    entryValueRes = com.hippo.ehviewer.R.array.gallery_site_entry_values,
                    state = gallerySite,
                )
                Preference(
                    title = stringResource(id = R.string.settings_u_config),
                    summary = stringResource(id = R.string.settings_u_config_summary),
                ) { navigate(UConfigScreenDestination) }
                Preference(
                    title = stringResource(id = R.string.settings_my_tags),
                    summary = stringResource(id = R.string.settings_my_tags_summary),
                ) { navigate(MyTagsScreenDestination) }
            } else {
                Preference(
                    title = stringResource(id = R.string.account_name),
                    summary = stringResource(id = R.string.settings_eh_identity_cookies_guest),
                ) {
                    launch {
                        awaitGuestSignInConfirmation()
                        returnToSignIn()
                    }
                }
            }
            var defaultFavSlot by Settings.defaultFavSlot.asMutableState()
            val disabled = stringResource(id = R.string.disabled_nav)
            val localFav = stringResource(id = R.string.local_favorites)
            val summary = when (defaultFavSlot) {
                -1 -> localFav
                in 0..9 -> Settings.favCat[defaultFavSlot]
                else -> stringResource(id = R.string.default_favorites_warning)
            }
            Preference(
                title = stringResource(id = R.string.default_favorites_collection),
                summary = summary,
            ) {
                launch {
                    val items = buildList {
                        add(disabled)
                        add(localFav)
                        if (hasSignedIn) {
                            addAll(Settings.favCat)
                        }
                    }
                    defaultFavSlot = awaitSelectItem(
                        items = items,
                        title = R.string.default_favorites_collection,
                        selected = defaultFavSlot + 2,
                    ) - 2
                }
            }
            SettingsSection(stringResource(id = R.string.settings_section_appearance))
            SimpleMenuPreferenceInt(
                title = stringResource(id = R.string.dark_theme),
                entry = com.hippo.ehviewer.R.array.night_mode_entries,
                entryValueRes = com.hippo.ehviewer.R.array.night_mode_values,
                state = Settings.theme.asMutableState(),
            )
            SwitchPreference(
                title = stringResource(id = R.string.black_dark_theme),
                state = Settings.blackDarkTheme.asMutableState(),
            )
            SimpleMenuPreference(
                title = stringResource(id = R.string.theme_palette_style),
                options = listOf(
                    0 to stringResource(id = R.string.theme_palette_tonal_spot),
                    1 to stringResource(id = R.string.theme_palette_vibrant),
                    2 to stringResource(id = R.string.theme_palette_expressive),
                    3 to stringResource(id = R.string.theme_palette_fidelity),
                    4 to stringResource(id = R.string.theme_palette_monochrome),
                ),
                state = Settings.themePaletteStyle.asMutableState(),
            )
            ThemePalettePreview()
            SwitchPreference(
                title = stringResource(id = R.string.harmonize_category_color),
                state = Settings.harmonizeCategoryColor.asMutableState(),
            )
            SettingsSection(stringResource(id = R.string.settings_section_browsing))
            SimpleMenuPreferenceInt(
                title = stringResource(id = R.string.settings_eh_launch_page),
                entry = com.hippo.ehviewer.R.array.launch_page_entries,
                entryValueRes = com.hippo.ehviewer.R.array.launch_page_entry_values,
                state = Settings.launchPage.asMutableState(),
            )
            val listMode = Settings.listMode.asMutableState()
            SimpleMenuPreferenceInt(
                title = stringResource(id = R.string.settings_eh_list_mode),
                entry = com.hippo.ehviewer.R.array.list_mode_entries,
                entryValueRes = com.hippo.ehviewer.R.array.list_mode_entry_values,
                state = listMode,
            )
            AnimatedVisibility(visible = listMode.value == 0) {
                IntSliderPreference(
                    maxValue = 140,
                    minValue = 20,
                    step = 23,
                    title = stringResource(id = R.string.list_tile_thumb_size),
                    state = Settings.listThumbSize.asMutableState(),
                )
            }
            AnimatedVisibility(visible = listMode.value == 1) {
                IntSliderPreference(
                    maxValue = 10,
                    minValue = 1,
                    title = stringResource(id = R.string.settings_eh_list_thumb_columns),
                    summary = stringResource(id = R.string.settings_eh_list_thumb_columns_summary),
                    state = Settings.listThumbColumns.asMutableState(),
                )
            }
            IntSliderPreference(
                maxValue = 10,
                minValue = 1,
                title = stringResource(id = R.string.settings_eh_detail_thumb_columns),
                summary = stringResource(id = R.string.settings_eh_detail_thumb_columns_summary),
                state = Settings.detailPreviewColumns.asMutableState(),
            )
            SwitchPreference(
                title = stringResource(id = R.string.preview_auto_complete),
                summary = stringResource(id = R.string.preview_auto_complete_summary),
                state = Settings.previewAutoComplete.asMutableState(),
            )
            SwitchPreference(
                title = stringResource(id = R.string.settings_eh_show_gallery_pages),
                summary = stringResource(id = R.string.settings_eh_show_gallery_pages_summary),
                state = Settings.showGalleryPages.asMutableState(),
            )
            SwitchPreference(
                title = stringResource(id = R.string.settings_eh_show_reading_progress),
                summary = stringResource(id = R.string.settings_eh_show_reading_progress_summary),
                state = Settings.showReadingProgress.asMutableState(),
            )
            SwitchPreference(
                title = stringResource(id = R.string.settings_eh_show_vote_status),
                state = Settings.showVoteStatus.asMutableState(),
            )
            if (hasSignedIn) {
                SwitchPreference(
                    title = stringResource(id = R.string.settings_eh_show_jpn_title),
                    summary = stringResource(id = R.string.settings_eh_show_jpn_title_summary),
                    state = Settings.showJpnTitle.asMutableState(),
                )
            }
            SettingsSection(stringResource(id = R.string.settings_section_details))
            val showComments = Settings.showComments.asMutableState()
            SwitchPreference(
                title = stringResource(id = R.string.settings_eh_show_gallery_comments),
                summary = stringResource(id = R.string.settings_eh_show_gallery_comments_summary),
                state = showComments,
            )
            AnimatedVisibility(visible = showComments.value) {
                val thresholdState = Settings.commentThreshold.asMutableState()
                val noneLabel = stringResource(id = R.string.comment_threshold_none)
                val defaultLabel = stringResource(R.string.comment_threshold_default, Settings.DEFAULT_COMMENT_THRESHOLD)
                val thresholdLabel: (Int) -> String = remember(noneLabel, defaultLabel) {
                    { value ->
                        when (value) {
                            COMMENT_THRESHOLD_DISABLED -> noneLabel
                            Settings.DEFAULT_COMMENT_THRESHOLD -> defaultLabel
                            else -> value.toString()
                        }
                    }
                }
                val thresholdValues = remember {
                    (-100..100).toMutableList().apply {
                        add(indexOf(Settings.DEFAULT_COMMENT_THRESHOLD), COMMENT_THRESHOLD_DISABLED)
                    }
                }
                ScrollableMenuPreferenceInt(
                    title = stringResource(id = R.string.settings_eh_show_gallery_comment_threshold),
                    summary = { value ->
                        if (value == COMMENT_THRESHOLD_DISABLED) {
                            stringResource(id = R.string.comment_threshold_disabled_summary)
                        } else {
                            stringResource(
                                id = R.string.settings_eh_show_gallery_comment_threshold_summary,
                                thresholdLabel(value),
                            )
                        }
                    },
                    values = thresholdValues,
                    state = thresholdState,
                    label = thresholdLabel,
                )
            }
            if (EhTagDatabase.translatable) {
                SwitchPreference(
                    title = stringResource(id = R.string.settings_eh_show_tag_translations),
                    summary = stringResource(id = R.string.settings_eh_show_tag_translations_summary),
                    state = Settings.showTagTranslations.asMutableState(),
                )
                UrlPreference(
                    title = stringResource(id = R.string.settings_eh_tag_translations_source),
                    url = stringResource(id = R.string.settings_eh_tag_translations_source_url),
                )
            }
            SettingsSection(stringResource(id = R.string.settings_section_filtering))
            Preference(
                title = stringResource(id = R.string.settings_eh_filter),
                summary = stringResource(id = R.string.settings_eh_filter_summary),
            ) { navigate(FilterScreenDestination) }
            SwitchPreference(
                title = stringResource(id = R.string.settings_eh_metered_network_warning),
                state = Settings.meteredNetworkWarning.asMutableState(),
            )
            if (hasSignedIn) {
                val showDawn = Settings.showDawnInfo.asMutableState()
                val showHv = Settings.showHvInfo.asMutableState()
                SwitchPreference(
                    title = stringResource(id = R.string.settings_eh_show_dawn_info),
                    summary = stringResource(id = R.string.settings_eh_show_dawn_info_summary),
                    state = showDawn,
                )
                SwitchPreference(
                    title = stringResource(id = R.string.settings_eh_show_hv_info),
                    summary = stringResource(id = R.string.settings_eh_show_hv_info_summary),
                    state = showHv,
                )
                AnimatedVisibility(visible = showDawn.value || showHv.value) {
                    val pickerTitle = stringResource(id = R.string.settings_eh_event_check_time)
                    Preference(title = pickerTitle) {
                        launch {
                            val time = LocalTime.fromSecondOfDay(Settings.requestNewsTime)
                            val (hour, minute) = awaitSelectTime(pickerTitle, time.hour, time.minute)
                            Settings.requestNewsTime = LocalTime(hour, minute).toSecondOfDay()
                        }
                    }
                }
            }
        }
    }
}
