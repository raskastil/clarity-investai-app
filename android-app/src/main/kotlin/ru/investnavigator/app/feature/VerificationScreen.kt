package ru.investnavigator.app.feature

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.investnavigator.app.R

private enum class DemoDocument(val label: Int) {
    PASSPORT(R.string.feature_document_passport),
    DRIVER(R.string.feature_document_driver),
    ID_CARD(R.string.feature_document_id),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VerificationScreen(back: () -> Unit) {
    var type by rememberSaveable { mutableStateOf<DemoDocument?>(null) }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var synthetic by remember { mutableStateOf(false) }
    var confirmed by remember { mutableStateOf(false) }
    var decoding by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val window = (LocalView.current.context as? Activity)?.window
    val showPhoto = photo != null
    DisposableEffect(window, showPhoto) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val securePreview = showPhoto && window != null && (window.attributes.flags and flag) == 0
        if (securePreview) window?.addFlags(flag)
        onDispose { if (securePreview) window?.clearFlags(flag) }
    }

    fun clearPreview() {
        photo = null
        synthetic = false
        confirmed = false
        failed = false
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            decoding = true
            scope.launch {
                try {
                    photo = withContext(Dispatchers.IO) {
                        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                            val edge = maxOf(info.size.width, info.size.height)
                            decoder.setTargetSampleSize(((edge + 1199) / 1200).coerceAtLeast(1))
                            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        }
                    }
                } catch (_: IOException) {
                    failed = true
                } catch (_: IllegalArgumentException) {
                    failed = true
                } catch (_: SecurityException) {
                    failed = true
                } finally {
                    decoding = false
                }
            }
        }
    }

    FeatureColumn(R.string.feature_demo_check, "demo_verification", back) {
        Text(stringResource(R.string.feature_demo_check_detail))
        if (confirmed) {
            Text(stringResource(R.string.feature_demo_check_confirmed), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            FeatureButton(R.string.feature_done, "document_done", click = back)
            return@FeatureColumn
        }
        SectionTitle(R.string.feature_document_type)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DemoDocument.entries.forEach { option ->
                FilterChip(
                    selected = type == option, enabled = !decoding,
                    onClick = { clearPreview(); type = option }, label = { Text(stringResource(option.label)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("document_${option.name.lowercase()}"),
                )
            }
        }
        if (decoding) LoadingMark()
        if (failed) ErrorLine(R.string.feature_document_error)
        val currentPhoto = photo
        val currentType = type
        when {
            currentPhoto != null -> Image(
                currentPhoto.asImageBitmap(), stringResource(R.string.feature_document_preview),
                Modifier.fillMaxWidth().heightIn(max = 280.dp).testTag("document_preview"), contentScale = ContentScale.Fit,
            )
            synthetic && currentType != null -> FeatureCard {
                Text(stringResource(R.string.feature_document_example_label), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
                Text(stringResource(currentType.label), style = MaterialTheme.typography.headlineSmall)
                HorizontalDivider()
                Text(stringResource(R.string.feature_document_example_copy), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (currentPhoto != null || synthetic) {
            FeatureButton(R.string.feature_confirm, "document_confirm") {
                clearPreview()
                confirmed = true
            }
            TextButton(onClick = ::clearPreview, modifier = Modifier.heightIn(min = 48.dp).testTag("document_retry")) {
                Text(stringResource(R.string.feature_retry))
            }
        } else {
            FeatureButton(R.string.feature_document_pick, "document_pick", currentType != null && !decoding) {
                clearPreview()
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            OutlinedButton(
                onClick = { clearPreview(); synthetic = true },
                enabled = currentType != null && !decoding,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("document_example"),
            ) { Text(stringResource(R.string.feature_document_example)) }
        }
        TextButton(onClick = back, modifier = Modifier.heightIn(min = 48.dp).testTag("document_skip")) {
            Text(stringResource(R.string.feature_skip))
        }
    }
}
