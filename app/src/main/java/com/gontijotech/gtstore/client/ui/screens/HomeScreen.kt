package com.gontijotech.gtstore.client.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gontijotech.gtstore.client.data.CatalogCounters
import com.gontijotech.gtstore.client.ui.components.GuideIllustrationCanvas
import com.gontijotech.gtstore.client.ui.components.StatsTelemetryBar
import com.gontijotech.gtstore.client.ui.theme.GTColors
import com.gontijotech.gtstore.client.ui.theme.JetBrainsMonoFamily
import com.gontijotech.gtstore.client.ui.theme.SpaceGroteskFamily
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    counters: CatalogCounters,
    onCopyPix: () -> Unit,
    onEnterCatalog: () -> Unit,
    onOpenSupportWhatsApp: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pixCopied by remember { mutableStateOf(false) }

    LaunchedEffect(pixCopied) {
        if (pixCopied) {
            delay(2_500L)
            pixCopied = false
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 780.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 14.dp)
                .padding(bottom = 72.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Card Projeto Independente + Pix
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = GTColors.SurfaceCard,
                border = BorderStroke(1.dp, GTColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0x280070D1),
                        border = BorderStroke(1.dp, Color(0x730070D1))
                    ) {
                        Text(
                            text = "PROJETO INDEPENDENTE",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = SpaceGroteskFamily,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            ),
                            color = Color(0xFF82C4FF),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }

                    Text(
                        text = "Bem-vindo à GTSTORE",
                        style = MaterialTheme.typography.headlineMedium,
                        color = Color.White
                    )

                    Text(
                        text = "Este é um projeto independente que precisa de recursos para se manter no ar, custear infraestrutura e continuar trazendo atualizações. Aceitamos doações de qualquer valor via Pix para apoiar o projeto.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color(0xFFCBD5E1)
                    )

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = GTColors.SurfaceInner,
                        border = BorderStroke(1.dp, GTColors.Emerald.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = "DOAÇÃO VIA PIX",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = SpaceGroteskFamily,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.6.sp
                                    ),
                                    color = GTColors.Emerald
                                )
                                Text(
                                    text = "023.999.741-74",
                                    style = TextStyle(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 17.sp
                                    ),
                                    color = Color.White
                                )
                            }

                            Surface(
                                onClick = {
                                    pixCopied = true
                                    onCopyPix()
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0x2830D158),
                                border = BorderStroke(1.dp, GTColors.Emerald.copy(alpha = 0.55f)),
                                modifier = Modifier.testTag("copy_pix_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = if (pixCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                        contentDescription = "Copiar chave Pix",
                                        tint = GTColors.Emerald,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (pixCopied) "PIX COPIADO!" else "COPIAR PIX",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = GTColors.Emerald
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Contadores Globais
            StatsTelemetryBar(counters = counters)

            // Guia Rápido Ilustrado
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = GTColors.SurfaceCard,
                border = BorderStroke(1.dp, GTColors.BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                                contentDescription = null,
                                tint = GTColors.CobaltSoft,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Guia Rápido de Envio",
                                style = MaterialTheme.typography.titleLarge,
                                color = Color.White
                            )
                        }
                        Text(
                            text = "Leia antes de baixar",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF82C4FF)
                        )
                    }

                    val steps = remember { buildGuideSteps() }
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val twoColumns = maxWidth >= 560.dp
                        if (twoColumns) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                for (rowIdx in steps.indices step 2) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        GuideStepCard(
                                            step = steps[rowIdx],
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (rowIdx + 1 < steps.size) {
                                            GuideStepCard(
                                                step = steps[rowIdx + 1],
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                steps.forEach { step ->
                                    GuideStepCard(step = step, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }

                    Button(
                        onClick = onEnterCatalog,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.Transparent,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(0.dp),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("enter_catalog_button")
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    brush = Brush.horizontalGradient(
                                        listOf(Color(0xFF0070D1), Color(0xFF0055A4))
                                    ),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .padding(vertical = 15.dp, horizontal = 18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "ACESSAR CATÁLOGO DE JOGOS",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenSupportWhatsApp)
                            .padding(vertical = 6.dp)
                            .testTag("support_whatsapp_link"),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = buildAnnotatedString {
                                withStyle(SpanStyle(color = GTColors.TextMuted)) {
                                    append("Suporte ao usuário: ")
                                }
                                withStyle(
                                    SpanStyle(
                                        color = GTColors.WhatsAppGreen,
                                        fontWeight = FontWeight.Bold
                                    )
                                ) {
                                    append("WhatsApp (64) 99225-9727")
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

private data class GuideStepData(
    val number: Int,
    val title: String,
    val description: androidx.compose.ui.text.AnnotatedString
)

private fun buildGuideSteps(): List<GuideStepData> = listOf(
    GuideStepData(
        number = 1,
        title = "Mesma rede Wi-Fi",
        description = buildAnnotatedString {
            append("Conecte o ")
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) { append("celular") }
            append(" e o ")
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) { append("PS4") }
            append(" na mesma rede Wi-Fi (mesmo roteador).")
        }
    ),
    GuideStepData(
        number = 2,
        title = "Ative o BinLoader (9090)",
        description = buildAnnotatedString {
            append("Com o ")
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) { append("GoldHEN") }
            append(" ativo no PS4, vá nas configurações do GoldHEN e ative ")
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) { append("BinLoader Server") }
            append(".")
        }
    ),
    GuideStepData(
        number = 3,
        title = "Informe o IP do PS4",
        description = buildAnnotatedString {
            append("Veja o IP no PS4 em ")
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) {
                append("Configurações > Rede > Ver Status da Conexão")
            }
            append(", digite no campo ")
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) { append("PS4 IP") }
            append(" no topo e toque em ")
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) { append("OK") }
            append(".")
        }
    ),
    GuideStepData(
        number = 4,
        title = "Ordem e Modo de Envio",
        description = buildAnnotatedString {
            append("Envie na ordem: ")
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) {
                append("1º Game → 2º Update → 3º DLC")
            }
            append(". No ")
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) { append("Modo Direto") }
            append(" pode fechar o app. No ")
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) { append("Modo Proxy") }
            append(" o ")
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) {
                append("APK deve continuar aberto")
            }
            append(" (a ")
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) {
                append("tela do celular pode ficar desligada")
            }
            append(" normalmente, só não feche o app nem desligue o Wi-Fi) até terminar na TV.")
        }
    )
)

@Composable
private fun GuideStepCard(
    step: GuideStepData,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = GTColors.SurfaceInner,
        border = BorderStroke(1.dp, GTColors.BorderSubtle),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GuideIllustrationCanvas(stepNumber = step.number)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(GTColors.CobaltPrimary),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = step.number.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = SpaceGroteskFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        ),
                        color = Color.White
                    )
                }
                Text(
                    text = step.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White
                )
            }

            Text(
                text = step.description,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                ),
                color = Color(0xFFB7C4D6)
            )
        }
    }
}
