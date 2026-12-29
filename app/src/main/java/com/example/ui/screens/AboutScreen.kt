package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.example.ui.components.SectionHeader
import com.example.ui.components.StudioCard
import com.example.ui.theme.DimenzaAccentBarGradient
import com.example.ui.theme.DimenzaDeepNavy
import com.example.ui.theme.DimenzaElectricBlue
import com.example.ui.theme.DimenzaMagenta
import com.example.ui.theme.DimenzaNeonCyan
import com.example.ui.theme.DimenzaViolet
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.IceWhite
import com.example.ui.theme.MutedSteel

@Composable
fun AboutScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DimenzaDeepNavy)
            .testTag("about_screen"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("about_back_btn")) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = IceWhite,
                )
            }
            Text(
                text = stringResource(id = R.string.about_title),
                style = MaterialTheme.typography.titleLarge,
                color = IceWhite,
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                StudioCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = DimenzaElectricBlue.copy(alpha = 0.45f),
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(vertical = 10.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Box(
                                    modifier = Modifier
                                        .size(136.dp)
                                        .background(
                                            Brush.radialGradient(
                                                colors = listOf(
                                                    DimenzaElectricBlue.copy(alpha = 0.25f),
                                                    DimenzaViolet.copy(alpha = 0.14f),
                                                    Color.Transparent,
                                                ),
                                            ),
                                        ),
                                )
                                Image(
                                    painter = painterResource(id = R.drawable.dimenza_brand_logo),
                                    contentDescription = stringResource(id = R.string.app_name),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(104.dp)
                                        .clip(RoundedCornerShape(24.dp)),
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = stringResource(id = R.string.brand_wordmark),
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    letterSpacing = 2.5.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = IceWhite,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .width(84.dp)
                                    .height(2.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(DimenzaAccentBarGradient),
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(id = R.string.brand_byline),
                                style = MaterialTheme.typography.labelLarge,
                                color = DimenzaNeonCyan,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(id = R.string.about_category),
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSteel,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(id = R.string.about_version),
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedSteel,
                            )
                        }
                    }
                }
            }

            item {
                StudioCard(Modifier.fillMaxWidth()) {
                    SectionHeader("Brand Palette", "DIMENZA 3D visual identity system")
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SwatchPill("Navy", DimenzaDeepNavy, Modifier.weight(1f))
                        SwatchPill("Blue", DimenzaElectricBlue, Modifier.weight(1f))
                        SwatchPill("Cyan", DimenzaNeonCyan, Modifier.weight(1f))
                        SwatchPill("Violet", DimenzaViolet, Modifier.weight(1f))
                        SwatchPill("Magenta", DimenzaMagenta, Modifier.weight(1f))
                    }
                }
            }

            item {
                StudioCard(Modifier.fillMaxWidth()) {
                    SectionHeader("Platform & Privacy")
                    Spacer(modifier = Modifier.height(10.dp))
                    AboutInfoRow(Icons.Filled.CloudOff, "100% On-Device Processing", "Zero cloud uploads, zero paid APIs, works completely offline.", EmeraldVerified)
                    Spacer(modifier = Modifier.height(10.dp))
                    AboutInfoRow(Icons.Filled.Security, "Least-Privilege Permissions", "CameraX + zero-permission Android Photo Picker & SAF export.", DimenzaNeonCyan)
                    Spacer(modifier = Modifier.height(10.dp))
                    AboutInfoRow(Icons.Filled.ViewInAr, "Application ID", "com.aistudio.polyforgescanner.xkrvmq", DimenzaViolet)
                }
            }
        }
    }
}

@Composable
private fun SwatchPill(label: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            color = color,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, HairlineBorder),
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp),
            content = {},
        )
        Text(label, style = MaterialTheme.typography.labelSmall, color = MutedSteel)
    }
}

@Composable
private fun AboutInfoRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp).padding(top = 2.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = IceWhite)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MutedSteel)
        }
    }
}
