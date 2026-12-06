package mct.gui.components

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import mct.gui.model.TranslationApiKind

@Composable
fun ApiEngineFields(
    kind: TranslationApiKind,
    url: String,
    onUrlChange: (String) -> Unit,
    token: String,
    onTokenChange: (String) -> Unit,
    appId: String,
    onAppIdChange: (String) -> Unit,
    region: String,
    onRegionChange: (String) -> Unit,
) {
    var showToken by remember(kind) { mutableStateOf(false) }
    if (kind.requiresUrl) {
        ConfigTextField(
            value = url,
            onValueChange = onUrlChange,
            label = { Text("API 服务地址") },
            placeholder = { Text(kind.defaultUrl.orEmpty()) },
        )
    }
    if (kind.hasToken) {
        ConfigTextField(
            value = token,
            onValueChange = onTokenChange,
            label = { Text(kind.tokenLabel) },
            visualTransformation = if (showToken) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                TextButton(onClick = { showToken = !showToken }) {
                    Text(if (showToken) "隐藏" else "显示")
                }
            },
        )
    }
    if (kind.requiresAppId) {
        ConfigTextField(
            value = appId,
            onValueChange = onAppIdChange,
            label = { Text(kind.appIdLabel) },
        )
    }
    if (kind == TranslationApiKind.Azure) {
        ConfigTextField(
            value = region,
            onValueChange = onRegionChange,
            label = { Text("Region（可选）") },
            placeholder = { Text("例如 eastasia") },
        )
    }
}
