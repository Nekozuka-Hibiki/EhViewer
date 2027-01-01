package com.hippo.ehviewer.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ehviewer.core.i18n.R
import com.hippo.ehviewer.client.ArchiveBotClient
import com.hippo.ehviewer.client.ArchiveBotException
import com.hippo.ehviewer.client.parser.Archive
import com.hippo.ehviewer.client.parser.Funds
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

sealed interface ArchiveDownload {
    data class Official(val archive: Archive) : ArchiveDownload
    data class Bot(val url: String) : ArchiveDownload
}

@Composable
fun ArchiveList(
    funds: Funds,
    items: List<Archive>,
    gid: Long,
    token: String,
    onOfficialClick: (Archive) -> Unit,
    onBotDownload: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentFunds = stringResource(R.string.current_funds)
    val archiveFree = stringResource(R.string.archive_free)
    val archiveOriginal = stringResource(R.string.archive_original)
    val archiveResample = stringResource(R.string.archive_resample)
    val officialTab = stringResource(R.string.archive_official)
    val botTab = stringResource(R.string.archive_bot)
    val fundsStyle = MaterialTheme.typography.labelLarge
    val (hath, nonHath) = remember(items) { items.partition { it.isHath } }
    var tab by remember { mutableIntStateOf(0) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            PrimaryTabRow(
                selectedTabIndex = tab,
                containerColor = Color.Transparent,
            ) {
                Tab(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    text = { Text(text = officialTab) },
                    unselectedContentColor = MaterialTheme.colorScheme.onSurface,
                )
                Tab(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    text = { Text(text = botTab) },
                    unselectedContentColor = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (tab == 0) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(text = currentFunds, textAlign = TextAlign.Center)
            }
            item {
                FundsItem(
                    type = "GP",
                    amount = funds.gp,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = fundsStyle,
                )
            }
            item {
                FundsItem(
                    type = "C",
                    amount = funds.credit,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = fundsStyle,
                )
            }
            items(nonHath) {
                ArchiveItem(
                    name = if (it.res == "org") archiveOriginal else archiveResample,
                    cost = if (it.cost == "Free!") archiveFree else it.cost,
                    size = it.size,
                    onClick = { onOfficialClick(it) },
                )
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Text(text = "H@H")
                }
            }
            items(hath) {
                ArchiveItem(
                    name = if (it.res == "org") archiveOriginal else it.name,
                    cost = if (it.cost == "Free") archiveFree else it.cost,
                    size = it.size,
                    onClick = { onOfficialClick(it) },
                )
            }
        } else {
            item(span = { GridItemSpan(maxLineSpan) }) {
                ArchiveBotPanel(gid = gid, token = token, onDownload = onBotDownload)
            }
        }
    }
}

@Composable
private fun ArchiveBotPanel(
    gid: Long,
    token: String,
    onDownload: (String) -> Unit,
) {
    if (!ArchiveBotClient.isConfigured()) {
        Text(
            text = stringResource(R.string.archive_bot_not_configured),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
        )
        return
    }

    val networkError = stringResource(R.string.archive_bot_error_network)
    val errors = mapOf(
        1 to stringResource(R.string.archive_bot_error_param),
        2 to stringResource(R.string.archive_bot_error_key),
        3 to stringResource(R.string.archive_bot_error_banned),
        5 to stringResource(R.string.archive_bot_error_gp),
        6 to stringResource(R.string.archive_bot_error_parse),
        7 to stringResource(R.string.archive_bot_already_checked_in),
    )
    fun messageOf(error: Throwable): String = when (error) {
        is ArchiveBotException -> errors[error.code] ?: error.serverMessage ?: networkError
        else -> networkError
    }

    val scope = rememberCoroutineScope()
    var balance by remember { mutableStateOf<Int?>(null) }
    var balanceError by remember { mutableStateOf<String?>(null) }
    var reloadToken by remember { mutableIntStateOf(0) }
    var resolving by remember { mutableStateOf(false) }
    var resolveError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(gid, token, reloadToken) {
        balanceError = null
        try {
            balance = ArchiveBotClient.getBalance()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            balance = null
            balanceError = messageOf(e)
        }
    }

    fun startResolve(isOriginal: Boolean) {
        if (resolving) return
        resolving = true
        resolveError = null
        scope.launch {
            try {
                val url = ArchiveBotClient.resolve(gid, token)
                onDownload(ArchiveBotClient.prepareArchiveUrl(url, isOriginal))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                resolveError = messageOf(e)
            } finally {
                resolving = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = stringResource(R.string.archive_bot_balance), style = MaterialTheme.typography.labelLarge)
        val currentBalanceError = balanceError
        when {
            currentBalanceError != null -> {
                Text(
                    text = currentBalanceError,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
                TextButton(onClick = { reloadToken++ }, shapes = ButtonDefaults.shapes()) {
                    Text(text = stringResource(R.string.archive_bot_retry))
                }
            }
            balance == null -> CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            else -> FundsItem(
                type = "GP",
                amount = checkNotNull(balance) { "Archive Bot balance unavailable" },
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.labelLarge,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val costStyle = MaterialTheme.typography.labelMedium
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text = stringResource(R.string.archive_bot_cost_original), style = costStyle)
                Button(
                    onClick = { startResolve(isOriginal = true) },
                    enabled = !resolving,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.width(100.dp),
                ) {
                    Text(text = stringResource(R.string.archive_original))
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text = stringResource(R.string.archive_bot_cost_resample), style = costStyle)
                Button(
                    onClick = { startResolve(isOriginal = false) },
                    enabled = !resolving,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.width(100.dp),
                ) {
                    Text(text = stringResource(R.string.archive_resample))
                }
            }
        }
        if (resolving) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    text = stringResource(R.string.archive_bot_resolving),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        resolveError?.let {
            Text(text = it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun ArchiveItem(
    name: String,
    cost: String,
    size: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val labelStyle = MaterialTheme.typography.labelMedium
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = formatArchiveCost(cost),
            style = labelStyle,
        )
        Button(onClick = onClick, shapes = ButtonDefaults.shapes(), modifier = Modifier.width(100.dp)) {
            Text(text = name)
        }
        Text(
            text = normalizeSizeUnits(size),
            style = labelStyle,
        )
    }
}

private fun normalizeSizeUnits(size: String) = size
    .replace("GiB", "GB")
    .replace("MiB", "MB")
    .replace("KiB", "KB")

private fun formatArchiveCost(cost: String): String {
    val digits = cost.takeWhile { it.isDigit() }
    if (digits.isEmpty()) return cost
    val formatted = digits.toLongOrNull()?.let { String.format(Locale.US, "%,d", it) } ?: digits
    return formatted + cost.substring(digits.length)
}
