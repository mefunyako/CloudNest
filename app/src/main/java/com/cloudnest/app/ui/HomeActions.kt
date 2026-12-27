package com.cloudnest.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.cloudnest.app.CloudModel
import com.cloudnest.app.transfer.UploadSource

@Composable
internal fun BoxScope.HomeActions(
    model: CloudModel, path: String, visible: Boolean, expanded: Boolean,
    toggle: () -> Unit, close: () -> Unit, newFolder: () -> Unit, requestNotifications: () -> Unit,
) {
    val context = LocalContext.current
    var uploadDestination by rememberSaveable { mutableStateOf<String?>(null) }
    var showUploadPicker by rememberSaveable { mutableStateOf(false) }
    var showVideoPicker by rememberSaveable { mutableStateOf(false) }
    var systemPickerOpen by rememberSaveable { mutableStateOf(false) }
    var addedUploadFiles by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var filePickerError by rememberSaveable { mutableStateOf<String?>(null) }
    val uploadPreferences = remember(context) { context.getSharedPreferences("upload_picker", Context.MODE_PRIVATE) }
    var grantedLocation by remember(context, showUploadPicker) {
        val saved = if (showUploadPicker) uploadPreferences.getString("location", null)?.let(Uri::parse) else null
        mutableStateOf(saved?.takeIf { uri -> context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission } })
    }
    fun closePicker() {
        systemPickerOpen = false
        showUploadPicker = false
        showVideoPicker = false
        addedUploadFiles = emptyList()
        filePickerError = null
        uploadDestination = null
    }
    fun queueUpload(sources: List<UploadSource>) {
        val destination = uploadDestination
        closePicker()
        if (destination != null && sources.isNotEmpty()) {
            requestNotifications()
            model.upload(destination, sources)
        }
    }
    val upload = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        systemPickerOpen = false
        if (showUploadPicker) addedUploadFiles = (addedUploadFiles + uris.map(Uri::toString)).distinct()
    }
    val authorizeLocation = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        systemPickerOpen = false
        if (showUploadPicker && uri != null) {
            val resolver = context.contentResolver
            val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
            val grant = runCatching { resolver.takePersistableUriPermission(uri, read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                .recoverCatching { resolver.takePersistableUriPermission(uri, read) }
            if (grant.isSuccess) {
                uploadPreferences.edit { putString("location", uri.toString()) }
                grantedLocation = uri
            } else filePickerError = "无法访问所选位置，请重新选择。"
        }
    }
    val uploadPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        queueUpload(uris.map { UploadSource(it) })
    }
    fun openPicker(launch: () -> Unit) {
        if (systemPickerOpen) return
        filePickerError = null
        systemPickerOpen = true
        val message = try {
            launch()
            return
        } catch (_: ActivityNotFoundException) {
            "此设备没有可用的系统文件选择器"
        } catch (_: SecurityException) {
            "系统暂时无法打开文件选择器"
        }
        systemPickerOpen = false
        if (showUploadPicker) filePickerError = message else {
            uploadDestination = null
            model.showError(message)
        }
    }

    fun startUpload(open: () -> Unit) {
        close()
        uploadDestination = path
        open()
    }
    HomeAddMenu(visible, expanded, toggle, close,
        newFolder = { close(); newFolder() },
        upload = { startUpload { showUploadPicker = true } },
        uploadPhotos = {
            startUpload {
                openPicker { uploadPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            }
        },
        uploadVideo = { startUpload { showVideoPicker = true } })

    if (!LocalPageActive.current) return
    if (showUploadPicker) LocalUploadPicker(grantedLocation, visible = !systemPickerOpen, error = filePickerError,
        addedFiles = addedUploadFiles,
        close = ::closePicker,
        changeLocation = { openPicker { authorizeLocation.launch(grantedLocation) } },
        addFiles = { openPicker { upload.launch(arrayOf("*/*")) } },
        removeAddedFile = { addedUploadFiles = addedUploadFiles - it },
        upload = ::queueUpload)
    if (showVideoPicker) VideoUploadPicker(
        close = ::closePicker,
        upload = ::queueUpload)
}
