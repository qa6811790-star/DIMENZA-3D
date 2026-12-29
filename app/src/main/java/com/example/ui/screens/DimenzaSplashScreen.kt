package com.example.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.DimenzaAccentBarGradient
import com.example.ui.theme.DimenzaDeepNavy
import com.example.ui.theme.DimenzaElectricBlue
import com.example.ui.theme.DimenzaNeonCyan
import com.example.ui.theme.IceWhite
import com.example.ui.theme.MutedSteel
import kotlinx.coroutines.delay

/**
 * Clean, fast startup splash screen presenting the official DIMENZA 3D logo,
 * wordmark, and NEXORA Labs parent branding with a subtle blue/cyan glow.
 */
@Composable
fun DimenzaSplashScreen(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var visible by remember { mutableStateOf(false) }
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 360),
        label = "splash_alpha",
    )
    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.92f,
        animationSpec = tween(durationMillis = 420),
        label = "splash_scale",
    )

    LaunchedEffect(Unit) {
        visible = true
        delay(950)
        onFinished()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DimenzaDeepNavy)
            .testTag("dimenza_splash_screen"),
        contentAlignment = Alignment.Center,
    ) {
        // Subtle electric blue & neon cyan radial ambient glow behind logo
        Box(
            modifier = Modifier
                .size(340.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            DimenzaElectricBlue.copy(alpha = 0.22f),
                            DimenzaNeonCyan.copy(alpha = 0.10f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .alpha(alpha)
                .scale(scale)
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Image(
                painter = painterResource(id = R.drawable.dimenza_brand_logo),
                contentDescription = stringResource(id = R.string.app_name),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(132.dp)
                    .clip(RoundedCornerShape(30.dp)),
            )
            Spacer(modifier = Modifier.height(22.dp))
            Text(
                text = stringResource(id = R.string.brand_wordmark),
                style = MaterialTheme.typography.headlineLarge.copy(
                    letterSpacing = 3.sp,
                    fontWeight = FontWeight.Bold,
                ),
                color = IceWhite,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .width(96.dp)
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(DimenzaAccentBarGradient),
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = stringResource(id = R.string.brand_subhead),
                style = MaterialTheme.typography.bodySmall,
                color = MutedSteel,
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 40.dp)
                .alpha(alpha),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "FROM",
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 2.sp),
                color = MutedSteel.copy(alpha = 0.72f),
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(id = R.string.brand_parent_company),
                style = MaterialTheme.typography.titleSmall.copy(
                    letterSpacing = 1.8.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = DimenzaNeonCyan,
            )
        }
    }
}
