package com.syncplay.ui.filepicker

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.syncplay.databinding.ItemFolderBinding
import com.syncplay.databinding.ItemVideoBinding
import java.util.Locale

class FilePickerAdapter(
    private val onFolderClick: (FileItem.Folder) -> Unit,
    private val onVideoClick: (FileItem.Video) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    var items: List<FileItem> = emptyList()
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    override fun getItemViewType(position: Int): Int {
        return when (items[position]) {
            is FileItem.Folder -> 0
            is FileItem.Video -> 1
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == 0) {
            FolderViewHolder(ItemFolderBinding.inflate(inflater, parent, false))
        } else {
            VideoViewHolder(ItemVideoBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = items[position]
        if (holder is FolderViewHolder && item is FileItem.Folder) {
            holder.bind(item)
        } else if (holder is VideoViewHolder && item is FileItem.Video) {
            holder.bind(item)
        }
    }

    override fun getItemCount(): Int = items.size

    inner class FolderViewHolder(private val binding: ItemFolderBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(folder: FileItem.Folder) {
            binding.folderNameText.text = folder.name
            binding.itemCountText.text = "${folder.count} Items"
            binding.root.setOnClickListener { onFolderClick(folder) }
        }
    }

    inner class VideoViewHolder(private val binding: ItemVideoBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(video: FileItem.Video) {
            binding.videoNameText.text = video.name
            binding.videoSizeText.text = formatSize(video.sizeBytes)
            binding.root.setOnClickListener { onVideoClick(video) }
        }

        private fun formatSize(bytes: Long): String {
            if (bytes < 1024) return "$bytes B"
            val z = (63 - java.lang.Long.numberOfLeadingZeros(bytes)) / 10
            return String.format(Locale.US, "%.1f %sB", bytes.toDouble() / (1L shl (z * 10)), " KMGTPE"[z])
        }
    }
}
