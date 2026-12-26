package com.mihomo.tproxy.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mihomo.tproxy.core.AppInstance
import com.mihomo.tproxy.core.AppInventory
import com.mihomo.tproxy.vm.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun loadAppIconBitmap(ctx: Context, pkg: String, sizePx: Int = 96): ImageBitmap? = runCatching {
    val d = ctx.packageManager.getApplicationIcon(pkg)
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    d.setBounds(0, 0, sizePx, sizePx)
    d.draw(canvas)
    bmp.asImageBitmap()
}.getOrNull()

@Composable
fun AppsScreen(vm: SettingsViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val view = LocalView.current
    var apps by remember { mutableStateOf<List<AppInstance>?>(null) }
    var query by remember { mutableStateOf("") }
    var hideSystem by remember { mutableStateOf(true) }
    var onlySelected by remember { mutableStateOf(false) }
    var onlyClones by remember { mutableStateOf(false) }
    val s by vm.settings.collectAsStateWithLifecycle()
    var enabled by remember(s.perAppEnabled) { mutableStateOf(s.perAppEnabled) }
    var whitelist by remember(s.perAppWhitelist) { mutableStateOf(s.perAppWhitelist) }
    var selected by remember(s.perAppPackages) { mutableStateOf(s.perAppPackages) }
    val cs = MaterialTheme.colorScheme

    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { AppInventory.loadAll(ctx) } }

    fun saveAndExit() {
        val changed = selected != s.perAppPackages ||
            enabled != s.perAppEnabled ||
            whitelist != s.perAppWhitelist
        if (changed) {
            vm.applySettings(
                s.copy(
                    perAppEnabled = enabled,
                    perAppWhitelist = whitelist,
                    perAppPackages = selected
                )
            )
        }
        onBack()
    }

    BackHandler { saveAndExit() }

    val cloneCount = remember(apps) { apps?.count { it.userId > 0 } ?: 0 }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClick = { saveAndExit() }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("分应用代理", style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
                val modeDesc = when {
                    !enabled -> "全部应用走代理"
                    whitelist -> "白名单：仅选中的应用走代理 · 已选 ${selected.size}"
                    else -> "黑名单：选中的应用直连 · 已选 ${selected.size}"
                }
                Text(
                    modeDesc,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurfaceVariant
                )
            }
            Button(
                onClick = { saveAndExit() },
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text("保存", style = MaterialTheme.typography.labelLarge)
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = enabled && whitelist,
                onClick = { enabled = true; whitelist = true },
                label = { Text("仅选中走代理") },
                shape = CircleShape
            )
            FilterChip(
                selected = enabled && !whitelist,
                onClick = { enabled = true; whitelist = false },
                label = { Text("仅选中直连") },
                shape = CircleShape
            )
            FilterChip(
                selected = !enabled,
                onClick = { enabled = false },
                label = { Text("全部应用") },
                shape = CircleShape
            )
        }

        Spacer(Modifier.height(8.dp))

        TextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("搜索应用名、包名或 UID / 分身号", style = MaterialTheme.typography.bodyMedium) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(19.dp)) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Rounded.Close, contentDescription = "清除", modifier = Modifier.size(18.dp))
                    }
                }
            },
            singleLine = true,
            shape = CircleShape,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = cs.surfaceContainerHigh,
                unfocusedContainerColor = cs.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent
            ),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = hideSystem,
                onClick = { hideSystem = !hideSystem },
                label = { Text("隐藏系统应用") },
                shape = CircleShape
            )
            FilterChip(
                selected = onlySelected,
                onClick = { onlySelected = !onlySelected },
                label = { Text("仅看已选 (${selected.size})") },
                shape = CircleShape
            )
            if (cloneCount > 0) {
                FilterChip(
                    selected = onlyClones,
                    onClick = { onlyClones = !onlyClones },
                    label = { Text("分身 / 多开 ($cloneCount)") },
                    shape = CircleShape
                )
            }
            if (selected.isNotEmpty()) {
                FilterChip(
                    selected = false,
                    onClick = { selected = emptySet() },
                    label = { Text("清空已选") },
                    shape = CircleShape
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        val list = apps
        if (list == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp),
                contentAlignment = Alignment.Center
            ) {
                ExpressiveLoadingIndicator(modifier = Modifier.size(36.dp), color = cs.primary)
            }
        } else {
            val trimmedQ = query.trim()
            val filtered = remember(list, trimmedQ, selected, hideSystem, onlySelected, onlyClones) {
                list.asSequence()
                    .filter { !hideSystem || !it.system || selected.contains(it.key) }
                    .filter { !onlySelected || selected.contains(it.key) }
                    .filter { !onlyClones || it.userId > 0 }
                    .filter {
                        trimmedQ.isBlank() ||
                            it.label.contains(trimmedQ, true) ||
                            it.pkg.contains(trimmedQ, true) ||
                            it.uid.toString().contains(trimmedQ) ||
                            (it.userId > 0 && it.userId.toString() == trimmedQ) ||
                            it.userBadge.contains(trimmedQ, true)
                    }
                    .sortedWith(AppInventory.appPickerComparator(selected))
                    .toList()
            }
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 32.dp)
            ) {
                items(filtered, key = { it.key }) { app ->
                    val checked = selected.contains(app.key)
                    val corner by animateDpAsState(
                        targetValue = if (checked) 22.dp else 16.dp,
                        animationSpec = ExpressiveMotion.fastSpatial(),
                        label = "appCorner"
                    )
                    val bg by animateColorAsState(
                        targetValue = if (checked) cs.primaryContainer else cs.surfaceContainerLow,
                        animationSpec = ExpressiveMotion.fastEffects(),
                        label = "appBg"
                    )
                    val fg by animateColorAsState(
                        targetValue = if (checked) cs.onPrimaryContainer else cs.onSurface,
                        animationSpec = ExpressiveMotion.fastEffects(),
                        label = "appFg"
                    )
                    val iconBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = app.pkg) {
                        value = withContext(Dispatchers.IO) { loadAppIconBitmap(ctx, app.pkg) }
                    }
                    val interaction = remember { MutableInteractionSource() }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .expressivePressScale(interaction, 0.98f),
                        shape = RoundedCornerShape(corner),
                        color = bg
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = interaction,
                                    indication = ripple(color = fg)
                                ) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    if (!enabled) enabled = true
                                    selected = if (checked) selected - app.key else selected + app.key
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (iconBitmap != null) {
                                Image(
                                    bitmap = iconBitmap!!,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (checked) cs.primary else cs.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = app.label.take(1).uppercase(),
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = if (checked) cs.onPrimary else cs.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        app.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = fg,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (app.userBadge.isNotBlank()) {
                                        Spacer(Modifier.width(6.dp))
                                        TonalBadge(
                                            text = app.userBadge,
                                            containerColor = if (checked) cs.primary.copy(alpha = 0.16f) else cs.secondaryContainer,
                                            contentColor = if (checked) cs.primary else cs.onSecondaryContainer
                                        )
                                    }
                                }
                                val sub = if (app.userId > 0) "${app.pkg} · UID ${app.uid}" else app.pkg
                                Text(
                                    sub,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (checked) fg.copy(alpha = 0.78f) else cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(if (checked) cs.primary else cs.surfaceContainerHighest),
                                contentAlignment = Alignment.Center
                            ) {
                                if (checked) {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = cs.onPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
