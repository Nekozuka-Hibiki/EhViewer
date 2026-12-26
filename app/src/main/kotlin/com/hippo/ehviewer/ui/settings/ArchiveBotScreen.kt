package com.hippo.ehviewer.ui.settings

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import com.ehviewer.core.i18n.R
import com.ehviewer.core.util.launch
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.asMutableState
import com.hippo.ehviewer.client.ArchiveBotClient
import com.hippo.ehviewer.collectAsState
import com.hippo.ehviewer.ui.Screen
import com.hippo.ehviewer.ui.main.NavigationIcon
import com.hippo.ehviewer.ui.tools.awaitInputText
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator

@Destination<RootGraph>
@Composable
fun AnimatedVisibilityScope.ArchiveBotScreen(navigator: DestinationsNavigator) = Screen(navigator) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.archive_bot)) },
                navigationIcon = { NavigationIcon() },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .verticalScroll(rememberScrollState())
                .padding(paddingValues),
        ) {
            val archiveBotAddress by Settings.archiveBotAddress.collectAsState()
            val addressTitle = stringResource(id = R.string.settings_download_archive_bot_address)
            Preference(
                title = addressTitle,
                summary = archiveBotAddress,
            ) {
                launch {
                    val input = awaitInputText(
                        initial = Settings.archiveBotAddress.value,
                        title = addressTitle,
                        hint = ArchiveBotClient.DEFAULT_ADDRESS,
                    )
                    Settings.archiveBotAddress.value = input.trim().trimEnd('/').ifBlank { ArchiveBotClient.DEFAULT_ADDRESS }
                }
            }
            val archiveBotKey by Settings.archiveBotApiKey.collectAsState()
            val keyTitle = stringResource(id = R.string.settings_download_archive_bot_key)
            Preference(
                title = keyTitle,
                summary = stringResource(
                    if (archiveBotKey.isBlank()) {
                        R.string.settings_download_archive_bot_key_unset
                    } else {
                        R.string.settings_download_archive_bot_key_set
                    },
                ),
            ) {
                launch {
                    val input = awaitInputText(
                        initial = Settings.archiveBotApiKey.value,
                        title = keyTitle,
                    )
                    Settings.archiveBotApiKey.value = input.trim()
                }
            }
            val hasKey = archiveBotKey.isNotBlank()
            LaunchedEffect(hasKey) {
                if (!hasKey && Settings.archiveBotAutoCheckIn.value) {
                    Settings.archiveBotAutoCheckIn.value = false
                }
            }
            SwitchPreference(
                title = stringResource(id = R.string.settings_download_archive_bot_auto_checkin),
                summary = stringResource(
                    if (hasKey) {
                        R.string.settings_download_archive_bot_auto_checkin_summary
                    } else {
                        R.string.settings_download_archive_bot_auto_checkin_no_key
                    },
                ),
                state = Settings.archiveBotAutoCheckIn.asMutableState(),
                enabled = hasKey,
            )
        }
    }
}
