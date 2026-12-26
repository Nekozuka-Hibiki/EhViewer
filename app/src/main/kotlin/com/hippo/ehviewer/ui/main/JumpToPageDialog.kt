package com.hippo.ehviewer.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.ehviewer.core.i18n.R

/**
 * Jump dialog with an exact page-number input and four 25% step quick buttons
 * (25% / 50% / 75% / 100%). [onJump] receives a 1-based target page number.
 */
@Composable
fun JumpToPageDialog(
    title: String,
    totalPages: Int,
    initialPage: Int,
    onJump: (Int) -> Unit,
    onDismiss: () -> Unit,
    showFirstPage: Boolean = false,
) {
    var text by remember(totalPages) {
        mutableStateOf(initialPage.coerceIn(1, totalPages.coerceAtLeast(1)).toString())
    }
    val target = text.toIntOrNull()?.takeIf { it in 1..totalPages }

    fun jumpToPercent(percent: Int) {
        if (totalPages <= 0) return
        val zeroIndex = ((totalPages - 1).toLong() * percent / 100L).toInt().coerceIn(0, totalPages - 1)
        onJump(zeroIndex + 1)
        onDismiss()
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(text = title, style = MaterialTheme.typography.titleLarge)
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { input -> text = input.filter { it.isDigit() }.take(6) },
                    label = { Text(stringResource(id = R.string.page_range_label, totalPages)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showFirstPage) {
                        OutlinedButton(
                            onClick = {
                                onJump(1)
                                onDismiss()
                            },
                            enabled = totalPages > 0,
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(text = stringResource(id = R.string.jump_to_first_page), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                    listOf(25, 50, 75, 100).forEach { percent ->
                        OutlinedButton(
                            onClick = { jumpToPercent(percent) },
                            enabled = totalPages > 0,
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(text = "$percent%", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(id = android.R.string.cancel))
                    }
                    Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                    TextButton(
                        onClick = {
                            val page = target ?: return@TextButton
                            onJump(page)
                            onDismiss()
                        },
                        enabled = target != null,
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(stringResource(id = android.R.string.ok))
                    }
                }
            }
        }
    }
}
