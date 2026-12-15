package com.gontijotech.gtstore.client.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gontijotech.gtstore.client.ui.theme.GTColors
import com.gontijotech.gtstore.client.ui.theme.JetBrainsMonoFamily
import com.gontijotech.gtstore.client.ui.theme.SpaceGroteskFamily

@Composable
fun LicenseActivationScreen(
    isChecking: Boolean,
    isActivating: Boolean,
    errorMessage: String?,
    onActivate: (String) -> Unit,
    onContactSupport: () -> Unit
) {
    var licenseInput by rememberSaveable { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 28.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp),
            shape = RoundedCornerShape(20.dp),
            color = GTColors.SurfaceCard,
            border = BorderStroke(1.dp, GTColors.BorderHighlight)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = GTColors.CobaltMutedBg,
                    border = BorderStroke(1.dp, GTColors.CobaltPrimary.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = GTColors.CobaltBright,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "GTSTORE CLIENTE • ACESSO LICENCIADO",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = GTColors.CobaltSoft
                        )
                    }
                }

                if (isChecking) {
                    Spacer(modifier = Modifier.height(8.dp))
                    CircularProgressIndicator(
                        color = GTColors.CobaltBright,
                        modifier = Modifier.size(36.dp),
                        strokeWidth = 3.dp
                    )
                    Text(
                        text = "Verificando licença e assinatura do aparelho...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GTColors.TextSecondary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                } else {
                    Text(
                        text = "Ativar Licença",
                        fontFamily = SpaceGroteskFamily,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = GTColors.TextPrimary,
                        textAlign = TextAlign.Center
                    )

                    Text(
                        text = "Informe sua chave de acesso GTSTORE. Por segurança, a licença fica vinculada exclusivamente a este aparelho via Android Keystore.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GTColors.TextSecondary,
                        textAlign = TextAlign.Center
                    )

                    OutlinedTextField(
                        value = licenseInput,
                        onValueChange = { licenseInput = it.replace("\\s".toRegex(), "") },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isActivating,
                        singleLine = true,
                        label = { Text("Chave da Licença") },
                        placeholder = {
                            Text(
                                text = "Ex: GT-XXXX-XXXX-XXXX",
                                fontFamily = JetBrainsMonoFamily,
                                color = GTColors.TextMuted
                            )
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            fontFamily = JetBrainsMonoFamily,
                            color = GTColors.TextPrimary
                        ),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (!isActivating && licenseInput.isNotBlank()) {
                                    onActivate(licenseInput)
                                }
                            }
                        ),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GTColors.CobaltBright,
                            unfocusedBorderColor = GTColors.BorderSubtle,
                            focusedContainerColor = GTColors.SurfaceInner,
                            unfocusedContainerColor = GTColors.SurfaceInner,
                            focusedLabelColor = GTColors.CobaltSoft,
                            unfocusedLabelColor = GTColors.TextMuted,
                            cursorColor = GTColors.CobaltBright
                        )
                    )

                    if (!errorMessage.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    color = GTColors.Crimson.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = GTColors.Crimson,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Button(
                        onClick = { onActivate(licenseInput) },
                        enabled = !isActivating && licenseInput.trim().length >= 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = GTColors.CobaltPrimary,
                            contentColor = Color.White,
                            disabledContainerColor = GTColors.SurfaceElevated,
                            disabledContentColor = GTColors.TextMuted
                        ),
                        contentPadding = PaddingValues(horizontal = 18.dp)
                    ) {
                        if (isActivating) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(
                                text = "Ativar Acesso",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onContactSupport,
                        enabled = !isActivating,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, GTColors.WhatsAppGreen.copy(alpha = 0.45f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = GTColors.WhatsAppGreen
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SupportAgent,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(
                            text = "Solicitar ou Trocar Aparelho (WhatsApp)",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
