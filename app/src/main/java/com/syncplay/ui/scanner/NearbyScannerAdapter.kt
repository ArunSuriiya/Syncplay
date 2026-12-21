package com.syncplay.ui.scanner

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.syncplay.R
import com.syncplay.data.repository.NearbyRoomRepository.DiscoveredEndpoint

class NearbyScannerAdapter(
    private val onDeviceClicked: (DiscoveredEndpoint) -> Unit
) : RecyclerView.Adapter<NearbyScannerAdapter.ViewHolder>() {

    private val items = mutableListOf<DiscoveredEndpoint>()

    fun submitList(newItems: List<DiscoveredEndpoint>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val nameText: TextView = view.findViewById(R.id.deviceNameText)
        val connectBtn: MaterialButton = view.findViewById(R.id.connectButton)

        fun bind(endpoint: DiscoveredEndpoint) {
            nameText.text = endpoint.name
            connectBtn.setOnClickListener {
                onDeviceClicked(endpoint)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_nearby_device, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount() = items.size
}
