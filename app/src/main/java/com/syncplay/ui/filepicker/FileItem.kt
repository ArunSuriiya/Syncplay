package com.syncplay.ui.filepicker

import android.net.Uri

sealed class FileItem {
    data class Folder(val name: String, val count: Int, val bucketId: String) : FileItem()
    data class Video(val name: String, val sizeBytes: Long, val uri: Uri) : FileItem()
}
