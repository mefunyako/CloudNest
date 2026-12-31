package com.cloudnest.app.transfer

import com.cloudnest.app.data.DriveFile
import com.cloudnest.app.data.driveSelectionRoots
import com.cloudnest.app.data.parentPath

internal const val DOWNLOAD_DIRECTORY = "Download/云栖"

internal fun downloadSpecs(session: String, files: List<DriveFile>, wifi: Boolean): List<TransferSpec> {
    val roots = driveSelectionRoots(files)
    return roots.map { file ->
        val subfolder = when {
            file.directory -> file.name
            roots.size > 1 -> parentPath(file.path).substringAfterLast('/')
            else -> ""
        }
        TransferSpec(session = session, name = file.name, path = file.path,
            fileId = file.id, size = if (file.directory) -1 else file.bytes, wifi = wifi, folder = file.directory,
            downloadSubfolder = safeDownloadSubfolder(subfolder), thumbnail = file.thumbnail?.takeIf { it.length <= 2048 })
    }
}

internal fun safeDownloadSubfolder(name: String): String = name.map { character ->
    if (character in "/\\:*?\"<>|" || character.isISOControl()) '_' else character
}.joinToString("").trim().trimEnd('.', ' ')
