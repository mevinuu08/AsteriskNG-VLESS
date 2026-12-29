// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.about

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.ProjectInfo
import app.R
import features.vless.ui.ControlShape
import features.vless.ui.ListRow
import features.vless.ui.LocalVlessColors
import features.vless.ui.ScreenEdge
import features.vless.ui.SectionTitle

private const val ProjectSourceUri = "https://github.com/Asterisk4Magisk/AsteriskNG"
private const val TelegramChannelUri = "https://t.me/Asterisk4Magisk"
private const val AboutIconForegroundScale = 1.5f

@Composable
internal fun AboutHeader(
    modifier: Modifier = Modifier,
) {
    val colors = LocalVlessColors.current
    Row(
        modifier = modifier.padding(horizontal = ScreenEdge, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AboutAppIcon()
        Column {
            Text(
                text = ProjectInfo.PROJECT_NAME,
                style = MaterialTheme.typography.titleLarge,
                color = colors.ink,
            )
            Text(
                text = "v${ProjectInfo.VERSION_NAME} (${ProjectInfo.VERSION_CODE})",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.muted,
            )
        }
    }
}

@Composable
private fun AboutAppIcon(
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(56.dp)
            .clip(ControlShape)
            .background(colorResource(R.color.ic_launcher_background)),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .scale(AboutIconForegroundScale),
        )
    }
}

@Composable
internal fun AboutRuntime() {
    SectionTitle(text = stringResource(R.string.about_runtime))
    ListRow(
        title = "AndroidLibXrayLite",
        detail = ProjectInfo.ANDROID_LIB_XRAY_LITE_VERSION,
    )
    ListRow(
        title = "hev-socks5-tunnel",
        detail = ProjectInfo.HEV_SOCKS5_TUNNEL_VERSION,
    )
}

@Composable
internal fun AboutLinks() {
    val uriHandler = LocalUriHandler.current

    ListRow(
        title = stringResource(R.string.about_view_source),
        onClick = { uriHandler.openUri(ProjectSourceUri) },
    )
    ListRow(
        title = stringResource(R.string.about_join_telegram),
        onClick = { uriHandler.openUri(TelegramChannelUri) },
    )
}
