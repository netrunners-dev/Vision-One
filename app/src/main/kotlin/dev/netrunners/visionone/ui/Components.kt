package dev.netrunners.visionone.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.lifecycleScope
import dev.netrunners.visionone.R
import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.glasses.Preview
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the wearer sees right now. */
@Composable
fun GlassesPreview(preview: Preview, modifier: Modifier = Modifier) {
    val bitmap = remember { Bitmap.createBitmap(Preview.WIDTH, Preview.HEIGHT, Bitmap.Config.RGB_565) }
    var frame by remember { mutableIntStateOf(0) }
    LifecycleStartEffect(preview) {
        val drawing = lifecycleScope.launch {
            while (true) {
                if (preview.render(bitmap)) frame++
                delay(33)
            }
        }
        onStopOrDispose { drawing.cancel() }
    }
    val description = stringResource(R.string.preview)
    Canvas(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Color.Black)
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .aspectRatio(2f)
            .semantics { contentDescription = description },
    ) {
        frame // redraws when it changes
        // Whole steps keep every pixel of the screen the same size.
        val scale = (size.width / Preview.WIDTH).toInt().coerceAtLeast(1)
        val shown = IntSize(Preview.WIDTH * scale, Preview.HEIGHT * scale)
        val offset = IntOffset((size.width.toInt() - shown.width) / 2, (size.height.toInt() - shown.height) / 2)
        drawImage(bitmap.asImageBitmap(), dstOffset = offset, dstSize = shown, filterQuality = FilterQuality.None)
    }
}

@Composable
fun Glyph(@DrawableRes icon: Int, description: String?, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurface) =
    Icon(painterResource(icon), description, modifier, tint)

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(24.dp))
        .background(MaterialTheme.colorScheme.surfaceContainer)
        .padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    content = content,
)

@Composable
fun SwitchRow(title: String, checked: Boolean, hint: String? = null, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onChange(!checked) }.padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (hint != null) Hint(hint)
    }
    Switch(checked, onChange)
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

@Composable
fun Language.title() = stringResource(if (this == Language.English) R.string.english else R.string.serbian)

/** Returns a function that asks for the permissions when needed and runs its action once all are given. */
@Composable
fun rememberPermissionGate(permissions: List<String>, optional: List<String> = emptyList(), onDenied: () -> Unit = {}): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (permissions.all(::granted)) pending?.invoke() else onDenied()
        pending = null
    }
    return { action ->
        val missing = (permissions + optional).filterNot(::granted)
        if (missing.isEmpty() || permissions.all(::granted) && missing.all { it == Manifest.permission.POST_NOTIFICATIONS } && asked) {
            action()
        } else {
            asked = true
            pending = action
            launcher.launch(missing.toTypedArray())
        }
    }
}

/** Android only shows the notification question once, so there is no point in asking again. */
private var asked = false
