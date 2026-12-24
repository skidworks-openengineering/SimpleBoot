package skidworks.app.simpleboot

import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import skidworks.app.simpleboot.model.IsoFile
import skidworks.app.simpleboot.ui.theme.SimpleBootTheme
import skidworks.app.simpleboot.util.LogManager
import skidworks.app.simpleboot.util.MountController
import skidworks.app.simpleboot.util.MountMethod
import skidworks.app.simpleboot.util.MountStateStore
import skidworks.app.simpleboot.util.StorageManager
import skidworks.app.simpleboot.util.UsbMode

class MainActivity : ComponentActivity() {
    private var hasRoot by mutableStateOf<Boolean?>(null)
    private var checkingRoot by mutableStateOf(false)
    private var resumeCount by mutableIntStateOf(0)
    private val bootableImport by viewModels<BootableImportViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SimpleBootTheme {
                if (hasRoot == true) {
                    AppScreen(resumeCount, bootableImport)
                } else {
                    Scaffold(topBar = { SimpleBootTopBar() }) { padding ->
                        SetupPrompt(
                            title = stringResource(
                                if (checkingRoot) R.string.setup_checking_root else R.string.setup_root_required
                            ),
                            message = stringResource(R.string.setup_root_message),
                            action = stringResource(R.string.setup_root_action),
                            enabled = !checkingRoot,
                            onClick = ::checkRoot,
                            modifier = Modifier.padding(padding)
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeCount++
        if (hasRoot != true) checkRoot()
    }

    private fun checkRoot() {
        if (checkingRoot) return
        checkingRoot = true
        lifecycleScope.launch {
            try {
                hasRoot = withContext(Dispatchers.IO) {
                    try {
                        Shell.getCachedShell()?.takeUnless { it.isRoot }?.close()
                        Shell.getShell().isRoot
                    } catch (exception: Exception) {
                        LogManager.logToFile(this@MainActivity, "Root check failed: ${exception.message}")
                        false
                    }
                }
            } finally {
                checkingRoot = false
            }
        }
    }
}

@Composable
private fun AppScreen(resumeCount: Int, bootableImport: BootableImportViewModel) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var isoList by remember { mutableStateOf<List<IsoFile>>(emptyList()) }
    var currentMount by remember { mutableStateOf<MountStateStore.MountInfo?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    var hasStorageAccess by remember { mutableStateOf(Environment.isExternalStorageManager()) }
    var selectedIso by remember { mutableStateOf<IsoFile?>(null) }
    var selectedMethod by rememberSaveable { mutableStateOf(MountMethod.CONFIGFS) }
    var selectedUsbMode by rememberSaveable { mutableStateOf(UsbMode.USB_HDD) }
    var showCredits by rememberSaveable { mutableStateOf(false) }
    var bootableSource by rememberSaveable { mutableStateOf<BootableSource?>(null) }
    var operationInProgress by remember { mutableStateOf(false) }
    val busy = operationInProgress || bootableImport.importing

    LaunchedEffect(resumeCount, busy) {
        hasStorageAccess = Environment.isExternalStorageManager()
        if (busy || !hasStorageAccess) return@LaunchedEffect
        val (files, mount) = withContext(Dispatchers.IO) {
            StorageManager.ensureDirectories()
            StorageManager.getIsoFileList() to MountController.currentMount(context)
        }
        isoList = files
        currentMount = mount
    }

    val importMessage = bootableImport.message
    LaunchedEffect(importMessage) {
        if (importMessage != null) {
            bootableImport.clearMessage()
            coroutineScope.launch { snackbarHostState.showSnackbar(importMessage) }
        }
    }

    fun handleMount(iso: IsoFile, method: MountMethod, mode: UsbMode, readOnly: Boolean = true) {
        if (busy) return
        val unmounting = currentMount?.filePath == iso.path
        operationInProgress = true
        coroutineScope.launch {
            val message = try {
                val (result, mount) = withContext(Dispatchers.IO) {
                    val result = if (unmounting) MountController.unmount(context)
                    else MountController.mount(context, iso.path, method, mode, readOnly = readOnly)
                    result to MountController.currentMount(context)
                }
                currentMount = mount
                if (result.success && unmounting) {
                    context.getString(R.string.import_unmounted, iso.name)
                } else {
                    result.message
                }
            } finally {
                operationInProgress = false
            }
            snackbarHostState.showSnackbar(message)
        }
    }

    BackHandler(enabled = showCredits) { showCredits = false }

    if (showCredits) {
        CreditsScreen(onBack = { showCredits = false })
        return
    }

    Scaffold(
        topBar = {
            SimpleBootTopBar(actions = {
                LibraryActions(
                    onShareLog = {
                        val intent = LogManager.exportLogFile(context)
                        if (intent != null) {
                            context.startActivity(
                                Intent.createChooser(intent, context.getString(R.string.action_share_log))
                            )
                        } else {
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar(context.getString(R.string.message_no_log_file))
                            }
                        }
                    },
                    onCredits = { showCredits = true },
                    onAddBootable = if (hasStorageAccess) ({ bootableSource = BootableSource.CHOOSER }) else null,
                    canAddBootable = !busy
                )
            })
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        if (hasStorageAccess) {
            ImageLibrary(
                images = isoList,
                mounted = currentMount,
                method = selectedMethod,
                usbMode = selectedUsbMode,
                busy = busy,
                importing = bootableImport.importing,
                onMethodChange = { selectedMethod = it },
                onUsbModeChange = { selectedUsbMode = it },
                onImageClick = { selectedIso = it },
                modifier = Modifier.padding(padding)
            )
        } else {
            SetupPrompt(
                title = stringResource(R.string.setup_storage_title),
                message = stringResource(R.string.setup_storage_message),
                action = stringResource(R.string.setup_storage_action),
                enabled = true,
                onClick = {
                    val settings = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                    settings.data = "package:${context.packageName}".toUri()
                    context.startActivity(settings)
                },
                modifier = Modifier.padding(padding)
            )
        }
    }

    if (hasStorageAccess) {
        when (bootableSource) {
            BootableSource.CHOOSER -> AddBootableSourceDialog(
                onDismiss = { bootableSource = null },
                onSelect = { bootableSource = it }
            )
            BootableSource.EXTRACTED_ISO -> AddBootableDialog(
                resumeCount = resumeCount,
                onDismiss = { bootableSource = null },
                onAdd = { folder, type, label ->
                    bootableImport.add(context, folder, type, label)
                    bootableSource = null
                }
            )
            BootableSource.NETBOOT_LINK -> AddNetbootDialog(
                onDismiss = { bootableSource = null },
                onAdd = { link ->
                    bootableImport.addNetbootLink(context, link)
                    bootableSource = null
                }
            )
            null -> Unit
        }
    }

    val image = selectedIso
    if (image != null) {
        val mounted = currentMount?.takeIf { it.filePath == image.path }
        val usesUsb = selectedMethod != MountMethod.LOOPBACK
        val mode = if (image.extractedType != null || image.isNetboot) UsbMode.USB_HDD else selectedUsbMode
        val allowsWrite = !usesUsb || mode != UsbMode.CD_ROM
        var readOnly by remember(image.path) { mutableStateOf(true) }

        AlertDialog(
            onDismissRequest = { selectedIso = null },
            title = {
                Text(
                    stringResource(
                        if (mounted == null) R.string.dialog_mount_title else R.string.dialog_unmount_title
                    )
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(image.name)
                    if (mounted == null) {
                        Text(stringResource(R.string.dialog_mount_method, selectedMethod.displayName()))
                        if (usesUsb) Text(stringResource(R.string.dialog_usb_method, mode.displayName()))
                        if (allowsWrite) {
                            Column(Modifier.selectableGroup()) {
                                MountAccessOption(stringResource(R.string.access_read_only), readOnly) { readOnly = true }
                                MountAccessOption(stringResource(R.string.access_read_write), !readOnly) { readOnly = false }
                            }
                            if (!readOnly) Text(stringResource(R.string.dialog_writes_modify))
                        } else {
                            Text(stringResource(R.string.dialog_cdrom_read_only))
                        }
                    } else if (!mounted.readOnly && mounted.method != MountMethod.LOOPBACK) {
                        Text(stringResource(R.string.dialog_eject_hint))
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    LogManager.logToFile(context, "Mount action confirmed for ${image.name}")
                    handleMount(image, selectedMethod, mode, readOnly = readOnly || !allowsWrite)
                    selectedIso = null
                }) {
                    Text(stringResource(if (mounted != null) R.string.action_unmount else R.string.action_mount))
                }
            },
            dismissButton = {
                Button(onClick = {
                    LogManager.logToFile(context, "Mount dialog cancelled")
                    selectedIso = null
                }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}

@Composable
private fun MountAccessOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label)
    }
}
