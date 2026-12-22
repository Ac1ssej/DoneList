package com.donelist.app.ui.theme

import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.unit.IntOffset

internal fun <T> SnappySpring() = spring<T>(dampingRatio = 0.84f, stiffness = 520f)
internal fun <T> ExpandSpring() = spring<T>(dampingRatio = 0.88f, stiffness = 440f)
internal val EnterFade = fadeIn(tween(180))
internal val ExitFade = fadeOut(tween(130))
internal val TabSlide = SnappySpring<IntOffset>()
