// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless.ui

import androidx.compose.runtime.Composable

/** Desktops have no Back button. Material already closes sheets with Escape. */
@Composable
internal fun CloseOnBack(@Suppress("UNUSED_PARAMETER") onBack: () -> Unit) = Unit
