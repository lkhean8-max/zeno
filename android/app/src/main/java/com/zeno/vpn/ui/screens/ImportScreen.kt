package com.zeno.vpn.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.zeno.vpn.ui.components.GlassCard
import com.zeno.vpn.ui.components.QrScannerDialog
import com.zeno.vpn.ui.components.ScreenHeader
import com.zeno.vpn.ui.theme.*

@Composable
fun ImportScreen(
    importFeedback: String?,
    onImportRawText: (String, Boolean) -> Unit,
    onImportFileUri: (Uri, Boolean) -> Unit
) {
    val context = LocalContext.current
    var rawConfigInput by remember { mutableStateOf("") }
    var lockImported by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            onImportFileUri(uri, lockImported)
        }
    }

    if (showQrScanner) {
        QrScannerDialog(
            onQrScanned = { scanned ->
                showQrScanner = false
                rawConfigInput = scanned
                onImportRawText(scanned, lockImported)
            },
            onDismiss = { showQrScanner = false }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
    ) {
        ScreenHeader(
            title = "Import Config",
            subtitle = "Scan QR, paste URI or import file"
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GlassCard(
                modifier = Modifier
                    .weight(1f)
                    .clickable { showQrScanner = true }
            ) {
                Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, tint = NeonCyan)
                Spacer(modifier = Modifier.height(6.dp))
                Text("Scan QR", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Text("Camera", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            }

            GlassCard(
                modifier = Modifier
                    .weight(1f)
                    .clickable {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val clip = cm?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                        if (clip.isNotBlank()) {
                            rawConfigInput = clip
                            onImportRawText(clip, lockImported)
                        }
                    }
            ) {
                Icon(Icons.Rounded.ContentPaste, contentDescription = null, tint = CyberPurple)
                Spacer(modifier = Modifier.height(6.dp))
                Text("Clipboard", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Text("Paste URI", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            }

            GlassCard(
                modifier = Modifier
                    .weight(1f)
                    .clickable {
                        filePickerLauncher.launch(arrayOf("text/*", "application/json", "*/*"))
                    }
            ) {
                Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = ElectricBlue)
                Spacer(modifier = Modifier.height(6.dp))
                Text("File", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Text(".json / .txt", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (lockImported) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                    contentDescription = null,
                    tint = if (lockImported) CyberPurple else TextSecondary
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Lock Imported Config / File", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text(
                        "Block QR export, clipboard sharing & raw URI view inside app",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                Switch(
                    checked = lockImported,
                    onCheckedChange = { lockImported = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = SpaceBlack, checkedTrackColor = NeonCyan)
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "MANUAL URI OR CONFIG PAYLOAD",
                style = MaterialTheme.typography.labelSmall,
                color = NeonCyan
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = rawConfigInput,
                onValueChange = { rawConfigInput = it },
                placeholder = { Text("vless://... or vmess://... or trojan://... or ss://...") },
                minLines = 5,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = {
                    if (rawConfigInput.isNotBlank()) {
                        onImportRawText(rawConfigInput, lockImported)
                    }
                },
                enabled = rawConfigInput.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = NeonCyan),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = SpaceBlack)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Parse & Add Configuration", color = SpaceBlack)
            }
        }

        if (!importFeedback.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(14.dp))
            GlassCard(modifier = Modifier.fillMaxWidth(), highlighted = true) {
                Text(
                    text = importFeedback,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary
                )
            }
        }
    }
}
