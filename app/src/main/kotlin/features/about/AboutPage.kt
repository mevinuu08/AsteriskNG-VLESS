// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.about

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.LocalNavigator
import app.R
import features.vless.ui.VlessPage
import ui.layout.singleColumnPageWidth

@Composable
fun AboutPage(
    padding: PaddingValues,
) {
    val navigator = LocalNavigator.current

    VlessPage(
        padding = padding,
        title = stringResource(R.string.about_title),
        onBack = { navigator.pop() },
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .singleColumnPageWidth()
                .verticalScroll(rememberScrollState())
                .padding(contentPadding),
        ) {
            AboutHeader()
            AboutLinks()
            AboutRuntime()
        }
    }
}
