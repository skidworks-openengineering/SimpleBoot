package skidworks.app.simpleboot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import skidworks.app.simpleboot.model.ExtractedIsoType
import skidworks.app.simpleboot.util.Fat32BootImage
import skidworks.app.simpleboot.util.StorageManager

@Composable
internal fun AddBootableDialog(
    resumeCount: Int,
    onDismiss: () -> Unit,
    onAdd: (String, ExtractedIsoType, String) -> Unit
) {
    val context = LocalContext.current
    var folders by remember { mutableStateOf<List<String>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var selectedFolder by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedType by rememberSaveable { mutableStateOf<ExtractedIsoType?>(null) }
    var volumeLabel by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(resumeCount) {
        loadError = null
        try {
            folders = withContext(Dispatchers.IO) {
                StorageManager.ensureDirectories()
                StorageManager.getExtractedFolders()
            }
        } catch (e: IOException) {
            folders = emptyList()
            loadError = e.message
        } catch (_: SecurityException) {
            folders = emptyList()
            loadError = context.getString(R.string.error_allow_file_access_folders)
        }
    }

    val availableFolders = folders.orEmpty()
    val folder = selectedFolder?.takeIf { it in availableFolders }
    val type = selectedType
    val label = if (type == ExtractedIsoType.LINUX) volumeLabel.trim().uppercase(Locale.ROOT) else ""
    val validLabel = label.isEmpty() || Fat32BootImage.isValidLabel(label)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_add_extracted_iso)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when {
                    loadError != null -> Text(loadError.orEmpty())
                    folders == null -> Text(stringResource(R.string.status_looking_for_folders))
                    availableFolders.isEmpty() ->
                        Text(stringResource(R.string.extract_no_folders))
                    else -> {
                        Text(stringResource(R.string.extract_intro))
                        MountOptionField<String?>(
                            label = stringResource(R.string.field_extracted_folder),
                            value = folder,
                            options = availableFolders,
                            displayName = { it.orEmpty() },
                            enabled = true,
                            onSelected = { selectedFolder = it }
                        )
                        MountOptionField<ExtractedIsoType?>(
                            label = stringResource(R.string.field_iso_type),
                            value = type,
                            options = ExtractedIsoType.entries,
                            displayName = { isoType ->
                                if (isoType == null) "" else stringResource(
                                    when (isoType) {
                                        ExtractedIsoType.WINDOWS -> R.string.iso_type_windows
                                        ExtractedIsoType.LINUX -> R.string.iso_type_linux
                                    }
                                )
                            },
                            enabled = true,
                            onSelected = { selectedType = it }
                        )
                        if (type == ExtractedIsoType.LINUX) {
                            OutlinedTextField(
                                value = volumeLabel,
                                onValueChange = { volumeLabel = it },
                                label = { Text(stringResource(R.string.field_volume_label)) },
                                supportingText = {
                                    Text(
                                        stringResource(
                                            if (validLabel) R.string.volume_label_hint
                                            else R.string.volume_label_invalid
                                        )
                                    )
                                },
                                isError = !validLabel,
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (folder != null && type != null) onAdd(folder, type, label) },
                enabled = folder != null && type != null && validLabel
            ) { Text(stringResource(R.string.action_add)) }
        },
        dismissButton = { Button(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}
