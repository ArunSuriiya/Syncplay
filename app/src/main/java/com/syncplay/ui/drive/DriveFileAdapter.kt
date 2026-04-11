package com.syncplay.ui.drive

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.syncplay.data.remote.GoogleDriveService
import com.syncplay.databinding.ItemVideoBinding
import java.util.Locale

class DriveFileAdapter(
    private val onFileClick: (GoogleDriveService.DriveFile) -> Unit
) : RecyclerView.Adapter<DriveFileAdapter.ViewHolder>() {

    var files = listOf<GoogleDriveService.DriveFile>()
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemVideoBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(files[position])
    }

    override fun getItemCount(): Int = files.size

    inner class ViewHolder(val binding: ItemVideoBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(file: GoogleDriveService.DriveFile) {
            binding.videoNameText.text = file.name
            binding.videoSizeText.text = formatSize(file.size)
            binding.root.setOnClickListener { onFileClick(file) }
            
            // Reusing item_video.xml which has an icon
            binding.videoIcon.setImageResource(android.R.drawable.ic_menu_slideshow)
        }

        private fun formatSize(size: Long): String {
            if (size <= 0) return "0 B"
            val units = arrayOf("B", "KB", "MB", "GB", "TB")
            val digitGroups = (Math.log10(size.toDouble()) / Math.log10(1024.0)).toInt()
            val value = size / Math.pow(1024.0, digitGroups.toDouble())
            return String.format(
                Locale.getDefault(),
                "%.1f %s",
                value,
                units[digitGroups]
            )
        }
    }
}
