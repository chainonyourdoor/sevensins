package com.seven.sins.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.seven.sins.engine.OAuthState
import com.seven.sins.ui.components.ClaudeSparkMark
import com.seven.sins.ui.theme.JetBrainsMonoFamily
import com.seven.sins.ui.theme.LocalAppFontFamily
import com.seven.sins.ui.theme.LocalClaudeColors
import com.seven.sins.ui.theme.UiStrings

@Composable
fun InAppLoginScreen(
    oauthState: OAuthState,
    targetProfileId: String = "1",
    strings: UiStrings,
    onStartLogin: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onSubmitManualCode: (String) -> Unit,
    onCancelLogin: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val clipboard = LocalClipboardManager.current
    var manualCode by remember(oauthState.authUrl, oauthState.profileId) { mutableStateOf("") }

    BackHandler {
        onCancelLogin()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bgPrimary)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            ClaudeSparkMark(size = 58.dp, floating = true)

            Spacer(Modifier.height(2.dp))

            Text(
                text = "Antigravity OAuth",
                fontFamily = appFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 24.sp,
                color = colors.textPrimary,
                textAlign = TextAlign.Center
            )

            Text(
                text = "${strings.profileLabel} #$targetProfileId",
                fontFamily = appFont,
                fontSize = 13.5.sp,
                color = colors.textSecondary,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(10.dp))

            if (!oauthState.active) {
                Button(
                    onClick = onStartLogin,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.onAccent
                    ),
                    contentPadding = PaddingValues(vertical = 15.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = strings.signInGoogle,
                        fontFamily = appFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                }

                TextButton(onClick = onCancelLogin) {
                    Text(
                        text = strings.cancel,
                        fontFamily = appFont,
                        fontSize = 13.5.sp,
                        color = colors.textSecondary
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(colors.bgSurface)
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (oauthState.authUrl.isNullOrBlank() || oauthState.verifying) {
                        CircularProgressIndicator(
                            color = colors.accent,
                            strokeWidth = 2.4.dp,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Text(
                        text = oauthState.statusMessage,
                        fontFamily = appFont,
                        fontSize = 14.sp,
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center
                    )

                    if (!oauthState.authUrl.isNullOrBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onOpenUrl(oauthState.authUrl) },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accent,
                                    contentColor = colors.onAccent
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.OpenInBrowser, null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.openBrowserAgain, fontFamily = appFont, fontSize = 13.sp)
                            }
                            Button(
                                onClick = { clipboard.setText(AnnotatedString(oauthState.authUrl)) },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.bgElevated,
                                    contentColor = colors.textPrimary
                                )
                            ) {
                                Icon(Icons.Outlined.ContentCopy, null, tint = colors.textPrimary, modifier = Modifier.size(17.dp))
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(colors.bgElevated)
                            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (manualCode.isEmpty()) {
                                Text(
                                    text = strings.pasteCodeHint,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 12.5.sp,
                                    color = colors.textTertiary
                                )
                            }
                            BasicTextField(
                                value = manualCode,
                                onValueChange = { manualCode = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 13.sp,
                                    color = colors.textPrimary
                                ),
                                cursorBrush = SolidColor(colors.accent),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.accentSurface)
                                .clickable {
                                    val clip = clipboard.getText()?.text?.trim().orEmpty()
                                    if (clip.isNotEmpty()) manualCode = clip
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Outlined.ContentPaste,
                                contentDescription = "Paste",
                                tint = colors.onHeroContainer,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }

                    Button(
                        onClick = { if (manualCode.isNotBlank()) onSubmitManualCode(manualCode) },
                        enabled = manualCode.isNotBlank() && !oauthState.verifying,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = colors.onAccent
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(strings.submitCode, fontFamily = appFont, fontWeight = FontWeight.SemiBold)
                    }

                    Text(
                        text = strings.cancel,
                        fontFamily = appFont,
                        fontSize = 13.sp,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .clickable { onCancelLogin() }
                            .padding(vertical = 4.dp)
                    )
                }
            }

            if (!oauthState.error.isNullOrBlank()) {
                Text(
                    text = oauthState.error,
                    fontFamily = appFont,
                    fontSize = 13.sp,
                    color = colors.danger,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
