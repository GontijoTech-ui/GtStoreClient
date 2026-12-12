package com.gontijotech.gtstore.client.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gontijotech.gtstore.client.data.CatalogGame
import com.gontijotech.gtstore.client.data.PackageKind
import com.gontijotech.gtstore.client.data.StorePackage
import com.gontijotech.gtstore.client.ui.PackageSendStatus
import com.gontijotech.gtstore.client.ui.components.PackageCoverImage
import com.gontijotech.gtstore.client.ui.theme.GTColors
import com.gontijotech.gtstore.client.ui.theme.JetBrainsMonoFamily
import com.gontijotech.gtstore.client.ui.theme.SpaceGroteskFamily

@Composable
fun DownloadsScreen(
    game: CatalogGame?,
    groupedPackages: Map<PackageKind, List<StorePackage>>,
    packageStatuses: Map<Int, PackageSendStatus>,
    onBackToCatalog: () -> Unit,
    onSendPackage: (StorePackage) -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBackToCatalog)

    if (game == null) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Nenhum jogo selecionado.",
                style = MaterialTheme.typography.bodyLarge,
                color = GTColors.TextMuted
            )
        }
        return
    }

    val sections = listOf(
        Triple(PackageKind.GAME, "1. Game Base", GTColors.Emerald),
        Triple(PackageKind.UPDATE, "2. Updates", GTColors.Amber),
        Triple(PackageKind.DLC, "3. DLCs / Extras", GTColors.CobaltSoft)
    )
    val hasAnyPackage = sections.any { !groupedPackages[it.first].isNullOrEmpty() }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 84.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .widthIn(max = 860.dp)
                .fillMaxSize()
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = GTColors.SurfaceCard,
                    border = BorderStroke(1.dp, GTColors.BorderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Surface(
                            onClick = onBackToCatalog,
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0x0FFFFFFF),
                            border = BorderStroke(1.dp, GTColors.BorderSubtle),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("back_to_catalog_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "Voltar",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "VOLTAR AO CATÁLOGO",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White
                                )
                            }
                        }

                        HorizontalDivider(color = GTColors.BorderSubtle)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PackageCoverImage(
                                coverSource = game.cover,
                                fallbackTitle = game.title,
                                modifier = Modifier
                                    .size(62.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(Color.Black)
                                    .border(1.dp, GTColors.BorderSubtle, RoundedCornerShape(11.dp))
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = game.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (game.associatedCusas.isNotEmpty()) {
                                        game.associatedCusas.joinToString(" • ")
                                    } else {
                                        game.cusa.ifBlank { "PlayStation 4" }
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp
                                    ),
                                    color = GTColors.TextMuted
                                )
                            }
                        }
                    }
                }
            }

            if (!hasAnyPackage) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = GTColors.SurfaceCard,
                        border = BorderStroke(1.dp, GTColors.BorderSubtle),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Nenhum arquivo encontrado para este jogo.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = GTColors.TextMuted,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(30.dp)
                        )
                    }
                }
            } else {
                var runningStep = 1
                sections.forEach { (kind, sectionTitle, accentColor) ->
                    val items = groupedPackages[kind].orEmpty()
                    if (items.isNotEmpty()) {
                        val startStep = runningStep
                        runningStep += items.size

                        item(key = "header_${kind.name}") {
                            KindSectionHeader(
                                title = sectionTitle,
                                count = items.size,
                                accentColor = accentColor
                            )
                        }

                        itemsIndexed(
                            items = items,
                            key = { idx, pkg -> "${kind.name}_${pkg.resolveIndex()}_$idx" }
                        ) { offset, pkg ->
                            val stepNumber = startStep + offset
                            val pkgIdx = pkg.resolveIndex()
                            val sendStatus = packageStatuses[pkgIdx] ?: PackageSendStatus.IDLE
                            DownloadTimelineCard(
                                stepNumber = stepNumber,
                                pkg = pkg,
                                kind = kind,
                                accentColor = accentColor,
                                status = sendStatus,
                                onSend = { onSendPackage(pkg) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KindSectionHeader(
    title: String,
    count: Int,
    accentColor: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(accentColor.copy(alpha = 0.13f))
            .padding(vertical = 8.dp, horizontal = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(3.5.dp)
                    .height(16.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accentColor)
            )
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = SpaceGroteskFamily,
                    letterSpacing = 0.7.sp
                ),
                color = accentColor
            )
        }
        Text(
            text = "$count item(ns)",
            style = MaterialTheme.typography.labelSmall,
            color = accentColor
        )
    }
}

@Composable
private fun DownloadTimelineCard(
    stepNumber: Int,
    pkg: StorePackage,
    kind: PackageKind,
    accentColor: Color,
    status: PackageSendStatus,
    onSend: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(13.dp),
        color = GTColors.SurfaceInner,
        border = BorderStroke(1.dp, GTColors.BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "${stepNumber}º",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = JetBrainsMonoFamily
                ),
                color = GTColors.CobaltBright,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(32.dp)
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = pkg.title.ifBlank { pkg.fileName }.ifBlank { "Pacote PS4" },
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = accentColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, accentColor)
                    ) {
                        Text(
                            text = kind.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = SpaceGroteskFamily,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = accentColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }

                    val meta = buildList {
                        val ver = pkg.formattedVersion()
                        if (ver.isNotBlank()) add(ver)
                        val sizeStr = pkg.formattedSize()
                        if (sizeStr.isNotBlank()) add(sizeStr)
                        val cusaStr = pkg.extractCusa()
                        if (cusaStr.isNotBlank()) add(cusaStr)
                    }.joinToString(" • ")

                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp
                            ),
                            color = GTColors.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            val (btnText, btnBg, btnFg, enabled) = when (status) {
                PackageSendStatus.IDLE -> Quad("ENVIAR PS4", GTColors.CobaltPrimary, Color.White, true)
                PackageSendStatus.SENDING -> Quad("AGUARDE...", Color(0xFF555555), Color.White, false)
                PackageSendStatus.SENT -> Quad("ENVIADO ✓", GTColors.Emerald, Color.Black, true)
                PackageSendStatus.FAILED -> Quad("TENTAR", GTColors.Crimson, Color.White, true)
            }

            Button(
                onClick = onSend,
                enabled = enabled,
                colors = ButtonDefaults.buttonColors(
                    containerColor = btnBg,
                    contentColor = btnFg,
                    disabledContainerColor = btnBg,
                    disabledContentColor = btnFg
                ),
                shape = RoundedCornerShape(9.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .height(42.dp)
                    .testTag("send_pkg_${pkg.resolveIndex()}")
            ) {
                Text(
                    text = btnText,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                    maxLines = 1
                )
            }
        }
    }
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
