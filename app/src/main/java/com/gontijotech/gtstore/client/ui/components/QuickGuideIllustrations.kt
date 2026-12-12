package com.gontijotech.gtstore.client.ui.components

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.gontijotech.gtstore.client.ui.theme.GTColors
import com.gontijotech.gtstore.client.ui.theme.JetBrainsMonoFamily
import com.gontijotech.gtstore.client.ui.theme.SpaceGroteskFamily

@Composable
fun PackageCoverImage(
    coverSource: String,
    fallbackTitle: String,
    modifier: Modifier = Modifier
) {
    val decodedBitmap = remember(coverSource) {
        if (coverSource.contains("base64,") ||
            coverSource.startsWith("iVBORw0KGgo") ||
            coverSource.startsWith("/9j/")
        ) {
            runCatching {
                val b64 = if (coverSource.contains("base64,")) {
                    coverSource.substringAfter("base64,")
                } else {
                    coverSource
                }
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        } else {
            null
        }
    }

    if (decodedBitmap != null) {
        Image(
            bitmap = decodedBitmap,
            contentDescription = fallbackTitle,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else if (coverSource.startsWith("http://", ignoreCase = true) ||
        coverSource.startsWith("https://", ignoreCase = true)
    ) {
        val context = LocalContext.current
        SubcomposeAsyncImage(
            model = ImageRequest.Builder(context)
                .data(coverSource)
                .crossfade(true)
                .build(),
            contentDescription = fallbackTitle,
            contentScale = ContentScale.Crop,
            modifier = modifier,
            loading = { CoverPlaceholder(title = fallbackTitle) },
            error = { CoverPlaceholder(title = fallbackTitle) }
        )
    } else {
        CoverPlaceholder(title = fallbackTitle, modifier = modifier)
    }
}

@Composable
fun CoverPlaceholder(
    title: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(GTColors.SurfaceInner),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = title.ifBlank { "PS4 PKG" },
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Bold,
            color = GTColors.TextMuted,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(8.dp)
        )
    }
}

@Composable
fun GuideIllustrationCanvas(
    stepNumber: Int,
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(112.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF070B13))
            .border(1.dp, GTColors.BorderSubtle, RoundedCornerShape(12.dp))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            when (stepNumber) {
                1 -> drawStep1Wifi(size.width, size.height, textMeasurer)
                2 -> drawStep2BinLoader(size.width, size.height, textMeasurer)
                3 -> drawStep3Ps4Ip(size.width, size.height, textMeasurer)
                else -> drawStep4Order(size.width, size.height, textMeasurer)
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawStep1Wifi(
    w: Float,
    h: Float,
    textMeasurer: TextMeasurer
) {
    val sx = w / 280f
    val sy = h / 120f

    drawCircle(
        color = Color(0x1F0070D1),
        radius = 28f * sx,
        center = Offset(140f * sx, 46f * sy)
    )
    drawArc(
        color = GTColors.CobaltPrimary,
        startAngle = 220f,
        sweepAngle = 100f,
        useCenter = false,
        topLeft = Offset(116f * sx, 26f * sy),
        size = Size(48f * sx, 38f * sy),
        style = Stroke(width = 3f * sx, cap = StrokeCap.Round)
    )
    drawArc(
        color = GTColors.CobaltSoft,
        startAngle = 220f,
        sweepAngle = 100f,
        useCenter = false,
        topLeft = Offset(125f * sx, 35f * sy),
        size = Size(30f * sx, 24f * sy),
        style = Stroke(width = 3f * sx, cap = StrokeCap.Round)
    )
    drawCircle(
        color = GTColors.Emerald,
        radius = 3.5f * sx,
        center = Offset(140f * sx, 58f * sy)
    )

    // Phone
    drawRoundRect(
        color = Color(0xFF101826),
        topLeft = Offset(34f * sx, 34f * sy),
        size = Size(38f * sx, 62f * sy),
        cornerRadius = CornerRadius(6f * sx, 6f * sx)
    )
    drawRoundRect(
        color = GTColors.CobaltSoft,
        topLeft = Offset(34f * sx, 34f * sy),
        size = Size(38f * sx, 62f * sy),
        cornerRadius = CornerRadius(6f * sx, 6f * sx),
        style = Stroke(width = 2f * sx)
    )
    drawRoundRect(
        color = Color(0xFF0A1220),
        topLeft = Offset(40f * sx, 42f * sy),
        size = Size(26f * sx, 42f * sy),
        cornerRadius = CornerRadius(2f * sx, 2f * sx)
    )
    drawCircle(
        color = GTColors.CobaltSoft,
        radius = 2.2f * sx,
        center = Offset(53f * sx, 90f * sy)
    )

    // Dashed connection line
    drawLine(
        color = GTColors.Emerald,
        start = Offset(78f * sx, 66f * sy),
        end = Offset(174f * sx, 66f * sy),
        strokeWidth = 2f * sx,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * sx, 5f * sx), 0f)
    )

    // PS4 trapezoid
    val ps4Path = Path().apply {
        moveTo(184f * sx, 48f * sy)
        lineTo(246f * sx, 48f * sy)
        lineTo(238f * sx, 84f * sy)
        lineTo(176f * sx, 84f * sy)
        close()
    }
    drawPath(ps4Path, color = Color(0xFF101826))
    drawPath(ps4Path, color = GTColors.CobaltPrimary, style = Stroke(width = 2f * sx))
    drawLine(
        color = GTColors.CobaltPrimary,
        start = Offset(181f * sx, 66f * sy),
        end = Offset(241f * sx, 66f * sy),
        strokeWidth = 2.5f * sx
    )
    val labelLayout = textMeasurer.measure(
        "PS4",
        style = TextStyle(
            color = Color(0xFFA5C7EB),
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = SpaceGroteskFamily
        )
    )
    drawText(
        labelLayout,
        topLeft = Offset(211f * sx - labelLayout.size.width / 2f, 70f * sy)
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawStep2BinLoader(
    w: Float,
    h: Float,
    textMeasurer: TextMeasurer
) {
    val sx = w / 280f
    val sy = h / 120f

    drawRoundRect(
        color = Color(0xFF101826),
        topLeft = Offset(28f * sx, 20f * sy),
        size = Size(224f * sx, 80f * sy),
        cornerRadius = CornerRadius(10f * sx, 10f * sx)
    )
    drawRoundRect(
        color = Color(0x22FFFFFF),
        topLeft = Offset(28f * sx, 20f * sy),
        size = Size(224f * sx, 80f * sy),
        cornerRadius = CornerRadius(10f * sx, 10f * sx),
        style = Stroke(width = 1.5f * sx)
    )

    drawRoundRect(
        color = Color(0x28FF9F0A),
        topLeft = Offset(44f * sx, 33f * sy),
        size = Size(78f * sx, 19f * sy),
        cornerRadius = CornerRadius(5f * sx, 5f * sx)
    )
    drawRoundRect(
        color = GTColors.Amber,
        topLeft = Offset(44f * sx, 33f * sy),
        size = Size(78f * sx, 19f * sy),
        cornerRadius = CornerRadius(5f * sx, 5f * sx),
        style = Stroke(width = 1.2f * sx)
    )
    val goldLayout = textMeasurer.measure(
        "GOLDHEN",
        style = TextStyle(
            color = Color(0xFFFFBE53),
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = SpaceGroteskFamily
        )
    )
    drawText(
        goldLayout,
        topLeft = Offset(83f * sx - goldLayout.size.width / 2f, 36f * sy)
    )

    val titleLayout = textMeasurer.measure(
        "BinLoader Server",
        style = TextStyle(
            color = GTColors.TextPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = SpaceGroteskFamily
        )
    )
    drawText(titleLayout, topLeft = Offset(44f * sx, 59f * sy))

    val portLayout = textMeasurer.measure(
        "Porta 9090 ativa",
        style = TextStyle(
            color = GTColors.TextMuted,
            fontSize = 8.5.sp,
            fontFamily = JetBrainsMonoFamily
        )
    )
    drawText(portLayout, topLeft = Offset(44f * sx, 76f * sy))

    // Toggle ON
    drawRoundRect(
        color = Color(0x3830D158),
        topLeft = Offset(192f * sx, 60f * sy),
        size = Size(44f * sx, 22f * sy),
        cornerRadius = CornerRadius(11f * sx, 11f * sx)
    )
    drawRoundRect(
        color = GTColors.Emerald,
        topLeft = Offset(192f * sx, 60f * sy),
        size = Size(44f * sx, 22f * sy),
        cornerRadius = CornerRadius(11f * sx, 11f * sx),
        style = Stroke(width = 1.8f * sx)
    )
    drawCircle(
        color = GTColors.Emerald,
        radius = 7.5f * sx,
        center = Offset(225f * sx, 71f * sy)
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawStep3Ps4Ip(
    w: Float,
    h: Float,
    textMeasurer: TextMeasurer
) {
    val sx = w / 280f
    val sy = h / 120f

    // Left box: PS4 network
    drawRoundRect(
        color = Color(0xFF101826),
        topLeft = Offset(20f * sx, 24f * sy),
        size = Size(104f * sx, 72f * sy),
        cornerRadius = CornerRadius(8f * sx, 8f * sx)
    )
    drawRoundRect(
        color = Color(0x22FFFFFF),
        topLeft = Offset(20f * sx, 24f * sy),
        size = Size(104f * sx, 72f * sy),
        cornerRadius = CornerRadius(8f * sx, 8f * sx),
        style = Stroke(width = 1.5f * sx)
    )
    val leftHeader = textMeasurer.measure(
        "REDE DO PS4",
        style = TextStyle(
            color = GTColors.TextMuted,
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = SpaceGroteskFamily
        )
    )
    drawText(leftHeader, topLeft = Offset(72f * sx - leftHeader.size.width / 2f, 34f * sy))

    drawRoundRect(
        color = Color(0xFF070B13),
        topLeft = Offset(30f * sx, 54f * sy),
        size = Size(84f * sx, 24f * sy),
        cornerRadius = CornerRadius(5f * sx, 5f * sx)
    )
    drawRoundRect(
        color = GTColors.CobaltSoft,
        topLeft = Offset(30f * sx, 54f * sy),
        size = Size(84f * sx, 24f * sy),
        cornerRadius = CornerRadius(5f * sx, 5f * sx),
        style = Stroke(width = 1.2f * sx)
    )
    val ipLayout = textMeasurer.measure(
        "192.168.0.15",
        style = TextStyle(
            color = Color.White,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = JetBrainsMonoFamily
        )
    )
    drawText(ipLayout, topLeft = Offset(72f * sx - ipLayout.size.width / 2f, 59f * sy))

    // Arrow
    val arrowPath = Path().apply {
        moveTo(130f * sx, 60f * sy)
        lineTo(150f * sx, 60f * sy)
        moveTo(144f * sx, 54f * sy)
        lineTo(151f * sx, 60f * sy)
        lineTo(144f * sx, 66f * sy)
    }
    drawPath(
        arrowPath,
        color = GTColors.Emerald,
        style = Stroke(width = 2.4f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )

    // Right box: App top bar
    drawRoundRect(
        color = Color(0xFF101826),
        topLeft = Offset(156f * sx, 32f * sy),
        size = Size(106f * sx, 56f * sy),
        cornerRadius = CornerRadius(9f * sx, 9f * sx)
    )
    drawRoundRect(
        color = GTColors.CobaltPrimary,
        topLeft = Offset(156f * sx, 32f * sy),
        size = Size(106f * sx, 56f * sy),
        cornerRadius = CornerRadius(9f * sx, 9f * sx),
        style = Stroke(width = 1.5f * sx)
    )
    val rightHeader = textMeasurer.measure(
        "BARRA SUPERIOR",
        style = TextStyle(
            color = Color(0xFF9ED0FF),
            fontSize = 7.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = SpaceGroteskFamily
        )
    )
    drawText(rightHeader, topLeft = Offset(209f * sx - rightHeader.size.width / 2f, 40f * sy))

    drawRoundRect(
        color = Color(0xFF070B13),
        topLeft = Offset(164f * sx, 59f * sy),
        size = Size(64f * sx, 19f * sy),
        cornerRadius = CornerRadius(4f * sx, 4f * sx)
    )
    val smallIpLayout = textMeasurer.measure(
        "192.168.0.15",
        style = TextStyle(
            color = Color.White,
            fontSize = 7.sp,
            fontFamily = JetBrainsMonoFamily
        )
    )
    drawText(smallIpLayout, topLeft = Offset(196f * sx - smallIpLayout.size.width / 2f, 63f * sy))

    drawRoundRect(
        color = GTColors.CobaltPrimary,
        topLeft = Offset(232f * sx, 59f * sy),
        size = Size(23f * sx, 19f * sy),
        cornerRadius = CornerRadius(4f * sx, 4f * sx)
    )
    val okLayout = textMeasurer.measure(
        "OK",
        style = TextStyle(
            color = Color.White,
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = SpaceGroteskFamily
        )
    )
    drawText(okLayout, topLeft = Offset(243.5f * sx - okLayout.size.width / 2f, 62f * sy))
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawStep4Order(
    w: Float,
    h: Float,
    textMeasurer: TextMeasurer
) {
    val sx = w / 280f
    val sy = h / 120f

    val rows = listOf(
        Triple(18f, "1º  GAME BASE", GTColors.Emerald to Color(0x2230D158)),
        Triple(48f, "2º  UPDATE", GTColors.Amber to Color(0x22FF9F0A)),
        Triple(78f, "3º  DLCs", GTColors.CobaltPrimary to Color(0x280070D1))
    )
    rows.forEach { (topY, text, colors) ->
        drawRoundRect(
            color = colors.second,
            topLeft = Offset(24f * sx, topY * sy),
            size = Size(152f * sx, 22f * sy),
            cornerRadius = CornerRadius(6f * sx, 6f * sx)
        )
        drawRoundRect(
            color = colors.first,
            topLeft = Offset(24f * sx, topY * sy),
            size = Size(152f * sx, 22f * sy),
            cornerRadius = CornerRadius(6f * sx, 6f * sx),
            style = Stroke(width = 1.4f * sx)
        )
        val layout = textMeasurer.measure(
            text,
            style = TextStyle(
                color = if (colors.first == GTColors.CobaltPrimary) GTColors.CobaltSoft else colors.first,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = SpaceGroteskFamily
            )
        )
        drawText(layout, topLeft = Offset(36f * sx, (topY + 4f) * sy))
    }

    drawRoundRect(
        color = GTColors.CobaltPrimary,
        topLeft = Offset(190f * sx, 42f * sy),
        size = Size(70f * sx, 34f * sy),
        cornerRadius = CornerRadius(8f * sx, 8f * sx)
    )
    val sendLayout = textMeasurer.measure(
        "ENVIAR PS4",
        style = TextStyle(
            color = Color.White,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = SpaceGroteskFamily
        )
    )
    drawText(
        sendLayout,
        topLeft = Offset(225f * sx - sendLayout.size.width / 2f, 52f * sy)
    )
}
