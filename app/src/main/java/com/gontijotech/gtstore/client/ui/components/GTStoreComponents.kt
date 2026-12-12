package com.gontijotech.gtstore.client.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.gontijotech.gtstore.client.R
import com.gontijotech.gtstore.client.data.CatalogCounters
import com.gontijotech.gtstore.client.ui.AppUpdateState
import com.gontijotech.gtstore.client.ui.InjectionModalState
import com.gontijotech.gtstore.client.ui.StoreScreen
import com.gontijotech.gtstore.client.ui.ToastKind
import com.gontijotech.gtstore.client.ui.ToastState
import com.gontijotech.gtstore.client.ui.theme.GTColors
import com.gontijotech.gtstore.client.ui.theme.JetBrainsMonoFamily
import com.gontijotech.gtstore.client.ui.theme.SpaceGroteskFamily

@Composable
fun GTStoreHeader(
    currentScreen: StoreScreen,
    isCloudOnline: Boolean,
    ps4IpInput: String,
    ipFocusRequester: FocusRequester,
    onBrandClick: () -> Unit,
    onNavHome: () -> Unit,
    onNavCatalog: () -> Unit,
    onPs4IpChange: (String) -> Unit,
    onSaveIp: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    val pulseTransition = rememberInfiniteTransition(label = "cloud_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.45f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color(0xE805070C),
        border = BorderStroke(1.dp, GTColors.BorderSubtle)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onBrandClick)
                        .padding(vertical = 4.dp, horizontal = 4.dp)
                        .testTag("brand_home_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SubcomposeAsyncImage(
                        model = ImageRequest.Builder(LocalContext.current)
                            .data("https://loja.gontijotech.com.br/logo.jpg")
                            .crossfade(true)
                            .build(),
                        contentDescription = "Logo GTSTORE",
                        contentScale = ContentScale.Crop,
                        loading = {
                            Image(
                                painter = painterResource(id = R.drawable.ic_launcher_foreground),
                                contentDescription = "Logo GTSTORE",
                                modifier = Modifier
                                    .size(34.dp)
                                    .background(Color(0xFF0D0D0D))
                            )
                        },
                        error = {
                            Image(
                                painter = painterResource(id = R.drawable.ic_launcher_foreground),
                                contentDescription = "Logo GTSTORE",
                                modifier = Modifier
                                    .size(34.dp)
                                    .background(Color(0xFF0D0D0D))
                            )
                        },
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .border(1.dp, GTColors.BorderHighlight, RoundedCornerShape(9.dp))
                    )
                    Text(
                        text = "GTSTORE",
                        style = TextStyle(
                            fontFamily = SpaceGroteskFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 19.sp,
                            letterSpacing = 1.4.sp,
                            brush = Brush.horizontalGradient(
                                listOf(Color.White, Color(0xFFA5C7EB))
                            )
                        )
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (currentScreen != StoreScreen.HOME) {
                        HeaderNavPill(
                            label = "INÍCIO",
                            icon = Icons.Rounded.Home,
                            highlighted = false,
                            onClick = onNavHome,
                            testTag = "nav_home_button"
                        )
                    }
                    if (currentScreen != StoreScreen.CATALOG) {
                        HeaderNavPill(
                            label = "CATÁLOGO",
                            icon = Icons.Rounded.SportsEsports,
                            highlighted = true,
                            onClick = onNavCatalog,
                            testTag = "nav_catalog_button"
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Cloud status chip
                val dotColor = if (isCloudOnline) GTColors.Emerald else GTColors.Crimson
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0x0DFFFFFF))
                        .border(1.dp, GTColors.BorderSubtle, CircleShape)
                        .padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .alpha(if (isCloudOnline) pulseAlpha else 1f)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = if (isCloudOnline) "Nuvem 24h" else "Offline",
                        style = MaterialTheme.typography.labelMedium,
                        color = GTColors.TextPrimary,
                        maxLines = 1
                    )
                }

                // PS4 IP chip
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(Color(0x0DFFFFFF))
                        .border(1.dp, GTColors.BorderSubtle, CircleShape)
                        .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Gamepad,
                        contentDescription = "IP do PS4",
                        tint = Color(0xFFCFE4FF),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "PS4 IP:",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFFCFE4FF),
                        maxLines = 1
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0x66000000))
                            .border(1.dp, Color(0x18FFFFFF), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (ps4IpInput.isEmpty()) {
                            Text(
                                text = "192.168.0.X",
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = GTColors.TextMuted,
                                    textAlign = TextAlign.Center
                                ),
                                maxLines = 1
                            )
                        }
                        BasicTextField(
                            value = ps4IpInput,
                            onValueChange = onPs4IpChange,
                            singleLine = true,
                            textStyle = TextStyle(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = Color.White,
                                textAlign = TextAlign.Center
                            ),
                            cursorBrush = SolidColor(GTColors.CobaltBright),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    focusManager.clearFocus()
                                    onSaveIp()
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(ipFocusRequester)
                                .testTag("ps4_ip_input")
                        )
                    }
                    Surface(
                        onClick = {
                            focusManager.clearFocus()
                            onSaveIp()
                        },
                        shape = CircleShape,
                        color = GTColors.CobaltPrimary,
                        modifier = Modifier.testTag("save_ip_button")
                    ) {
                        Text(
                            text = "OK",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderNavPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    highlighted: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (highlighted) Color(0x380070D1) else Color(0x10FFFFFF),
        border = BorderStroke(
            width = 1.dp,
            color = if (highlighted) Color(0x8C0070D1) else GTColors.BorderSubtle
        ),
        modifier = Modifier.testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (highlighted) Color(0xFF9ED0FF) else Color.White,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (highlighted) Color(0xFF9ED0FF) else Color.White,
                maxLines = 1
            )
        }
    }
}

@Composable
fun StatsTelemetryBar(
    counters: CatalogCounters,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StatTelemetryCard(
            label = "TOTAL PKGS",
            value = counters.total,
            accentColor = Color(0xFFA5C7EB),
            valueColor = Color.White,
            modifier = Modifier.weight(1f)
        )
        StatTelemetryCard(
            label = "GAME",
            value = counters.game,
            accentColor = GTColors.Emerald,
            valueColor = GTColors.Emerald,
            modifier = Modifier.weight(1f)
        )
        StatTelemetryCard(
            label = "UPDATE",
            value = counters.update,
            accentColor = GTColors.Amber,
            valueColor = GTColors.Amber,
            modifier = Modifier.weight(1f)
        )
        StatTelemetryCard(
            label = "DLC",
            value = counters.dlc,
            accentColor = GTColors.CobaltPrimary,
            valueColor = GTColors.CobaltSoft,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun StatTelemetryCard(
    label: String,
    value: Int,
    accentColor: Color,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(GTColors.SurfaceCard)
            .border(1.dp, GTColors.BorderSubtle, RoundedCornerShape(12.dp))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .background(accentColor)
                .align(Alignment.TopCenter)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = SpaceGroteskFamily,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = GTColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value.toString(),
                style = TextStyle(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                ),
                color = valueColor,
                maxLines = 1
            )
        }
    }
}

@Composable
fun InjectionStatusModal(
    state: InjectionModalState,
    onDismiss: () -> Unit,
    onContactSupport: (InjectionModalState.Error) -> Unit
) {
    if (state is InjectionModalState.Hidden) return

    val isPreparing = state is InjectionModalState.Preparing
    val borderColor = when (state) {
        is InjectionModalState.Preparing -> GTColors.CobaltPrimary.copy(alpha = 0.65f)
        is InjectionModalState.Success -> GTColors.Emerald.copy(alpha = 0.75f)
        is InjectionModalState.Error -> GTColors.Crimson.copy(alpha = 0.75f)
        else -> GTColors.BorderSubtle
    }

    Dialog(
        onDismissRequest = { if (!isPreparing) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !isPreparing,
            dismissOnClickOutside = !isPreparing
        )
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF0F1522),
            border = BorderStroke(1.2.dp, borderColor),
            tonalElevation = 12.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("injection_status_modal")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (state) {
                    is InjectionModalState.Preparing -> {
                        CircularProgressIndicator(
                            color = GTColors.CobaltBright,
                            trackColor = Color(0x380070D1),
                            strokeWidth = 3.5.dp,
                            modifier = Modifier.size(42.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "PREPARANDO TUDO, AGUARDE POR FAVOR...",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Seja paciente, aguarde! Estamos preparando o envio para o seu PS4.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFB9D3EE),
                            textAlign = TextAlign.Center
                        )
                    }

                    is InjectionModalState.Success -> {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Sucesso",
                            tint = GTColors.Emerald,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = if (state.isDirect) {
                                "Sucesso! Download Direto Iniciado"
                            } else {
                                "Sucesso! Download via Proxy Ativado"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = if (state.isDirect) {
                                "${state.packageTitle} foi enviado para o PS4 (${state.ps4Ip}).\n\nO console está baixando diretamente na velocidade máxima. Você já pode fechar ou enviar o próximo arquivo."
                            } else {
                                "${state.packageTitle} foi enviado para o PS4 (${state.ps4Ip}).\n\nO APK deve permanecer aberto e o Wi-Fi ligado até o download concluir na TV.\n\nVocê pode desligar a tela do celular normalmente, só não feche o aplicativo."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFB9D3EE),
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Button(
                            onClick = onDismiss,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0x1FFFFFFF),
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("modal_close_button")
                        ) {
                            Text("FECHAR", style = MaterialTheme.typography.labelLarge)
                        }
                    }

                    is InjectionModalState.Error -> {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = "Erro",
                            tint = GTColors.Crimson,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Falha no Envio para o PS4",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Não foi possível enviar ${state.packageTitle}.\n\nMotivo: ${state.reason}\n\nSe o erro continuar, contate o administrador pelo WhatsApp: (64) 99225-9727.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFFFB4AB),
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Button(
                            onClick = { onContactSupport(state) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = GTColors.WhatsAppGreen,
                                contentColor = Color(0xFF041B0C)
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("modal_whatsapp_button")
                        ) {
                            Text(
                                text = "CONTATAR ADMINISTRADOR (64 99225-9727)",
                                style = MaterialTheme.typography.labelMedium,
                                textAlign = TextAlign.Center
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = onDismiss,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0x1FFFFFFF),
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("modal_close_button")
                        ) {
                            Text("FECHAR", style = MaterialTheme.typography.labelLarge)
                        }
                    }

                    InjectionModalState.Hidden -> Unit
                }
            }
        }
    }
}

@Composable
fun FloatingToastBanner(
    toast: ToastState?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = toast != null,
        enter = fadeIn(tween(180)) + slideInVertically(spring()) { it / 2 },
        exit = fadeOut(tween(150)) + slideOutVertically { it / 2 },
        modifier = modifier
    ) {
        if (toast != null) {
            val accent = when (toast.kind) {
                ToastKind.SUCCESS -> GTColors.Emerald
                ToastKind.WARNING -> GTColors.Amber
                ToastKind.ERROR -> GTColors.Crimson
                ToastKind.INFO -> GTColors.CobaltPrimary
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFA111621),
                border = BorderStroke(1.dp, GTColors.BorderSubtle),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(5.dp)
                            .height(52.dp)
                            .background(accent)
                    )
                    Text(
                        text = toast.message,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Fechar aviso",
                            tint = Color(0x88FFFFFF)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AppUpdateDialog(
    state: AppUpdateState,
    onDismiss: () -> Unit,
    onConfirmUpdate: () -> Unit,
    onOpenInstallPermission: () -> Unit,
    onOpenInBrowser: (String) -> Unit
) {
    if (state is AppUpdateState.Hidden) return

    val isDownloading = state is AppUpdateState.Downloading
    val borderColor = when (state) {
        is AppUpdateState.Error -> GTColors.Crimson.copy(alpha = 0.75f)
        is AppUpdateState.NeedsInstallPermission -> GTColors.Amber.copy(alpha = 0.75f)
        else -> GTColors.CobaltPrimary.copy(alpha = 0.75f)
    }

    Dialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !isDownloading,
            dismissOnClickOutside = !isDownloading
        )
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF0F1522),
            border = BorderStroke(1.2.dp, borderColor),
            tonalElevation = 12.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("app_update_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (state) {
                    is AppUpdateState.Available -> {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = "Atualização disponível",
                            tint = GTColors.CobaltBright,
                            modifier = Modifier.size(42.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Nova Atualização Disponível",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Versão atual: v${state.currentVersion}  ->  Nova: ${state.release.tagName}",
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = GTColors.CobaltSoft
                            ),
                            textAlign = TextAlign.Center
                        )

                        if (state.release.releaseNotes.isNotBlank()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 150.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0x55000000))
                                    .border(1.dp, GTColors.BorderSubtle, RoundedCornerShape(12.dp))
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp)
                            ) {
                                Text(
                                    text = state.release.releaseNotes,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFB9D3EE)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(18.dp))
                        Button(
                            onClick = onConfirmUpdate,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = GTColors.CobaltPrimary,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("update_confirm_button")
                        ) {
                            Text("ATUALIZAR AGORA", style = MaterialTheme.typography.labelLarge)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = onDismiss,
                            border = BorderStroke(1.dp, GTColors.BorderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = GTColors.TextSecondary
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("update_later_button")
                        ) {
                            Text("MAIS TARDE", style = MaterialTheme.typography.labelLarge)
                        }
                    }

                    is AppUpdateState.Downloading -> {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = "Baixando atualização",
                            tint = GTColors.CobaltBright,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Baixando ${state.release.tagName}...",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        if (state.progress > 0f) {
                            LinearProgressIndicator(
                                progress = { state.progress },
                                color = GTColors.CobaltBright,
                                trackColor = Color(0x380070D1),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(CircleShape)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "${(state.progress * 100).toInt()}%",
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = GTColors.CobaltSoft
                                )
                            )
                        } else {
                            LinearProgressIndicator(
                                color = GTColors.CobaltBright,
                                trackColor = Color(0x380070D1),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(CircleShape)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Iniciando download...",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFB9D3EE)
                            )
                        }
                    }

                    is AppUpdateState.NeedsInstallPermission -> {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = "Permissão de instalação necessária",
                            tint = GTColors.Amber,
                            modifier = Modifier.size(42.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Permitir Instalação",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "O APK ${state.release.tagName} foi baixado.\n\nAtive \"Permitir desta fonte\" nas configurações do Android para concluir a atualização.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFB9D3EE),
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Button(
                            onClick = onOpenInstallPermission,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = GTColors.CobaltPrimary,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("update_permission_button")
                        ) {
                            Text("ABRIR CONFIGURAÇÕES", style = MaterialTheme.typography.labelLarge)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = onDismiss,
                            border = BorderStroke(1.dp, GTColors.BorderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = GTColors.TextSecondary
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("update_cancel_button")
                        ) {
                            Text("FECHAR", style = MaterialTheme.typography.labelLarge)
                        }
                    }

                    is AppUpdateState.Error -> {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = "Erro na atualização",
                            tint = GTColors.Crimson,
                            modifier = Modifier.size(42.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Erro ao Atualizar",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFFFB4AB),
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        if (state.release.apkDownloadUrl.isNotBlank()) {
                            Button(
                                onClick = onConfirmUpdate,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = GTColors.CobaltPrimary,
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(vertical = 12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("update_retry_button")
                            ) {
                                Text("TENTAR NOVAMENTE", style = MaterialTheme.typography.labelLarge)
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        OutlinedButton(
                            onClick = { onOpenInBrowser(state.release.htmlUrl) },
                            border = BorderStroke(1.dp, GTColors.BorderHighlight),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = GTColors.CobaltSoft
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("update_browser_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("BAIXAR NO NAVEGADOR", style = MaterialTheme.typography.labelLarge)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = onDismiss,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0x1FFFFFFF),
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("update_close_button")
                        ) {
                            Text("FECHAR", style = MaterialTheme.typography.labelLarge)
                        }
                    }

                    AppUpdateState.Hidden -> Unit
                }
            }
        }
    }
}
