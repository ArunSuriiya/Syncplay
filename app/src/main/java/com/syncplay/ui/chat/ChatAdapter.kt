package com.syncplay.ui.chat

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.syncplay.data.model.ChatMessage
import com.syncplay.databinding.ItemChatMessageBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Base64
import coil.load
import coil.transform.CircleCropTransformation
import android.widget.SeekBar
import java.io.File
import java.io.FileOutputStream
import android.os.Handler
import android.os.Looper
import android.widget.ImageButton

class ChatAdapter : RecyclerView.Adapter<ChatAdapter.ChatViewHolder>() {

    private val items = mutableListOf<ChatMessage>()
    private val timeFormatter = SimpleDateFormat("hh:mm a", Locale.getDefault())

    private var selfUserId: String = ""
    private var selfAvatarUri: String? = null
    private var selfDisplayName: String = ""
    private var selfIsHost: Boolean = false
    
    private var mediaPlayer: MediaPlayer? = null
    private var playingMsgId: String? = null
    private var handler = Handler(Looper.getMainLooper())
    private var progressRunnable: Runnable? = null
    private var currentActiveHolder: ChatViewHolder? = null

    fun submitList(
        newItems: List<ChatMessage>,
        userId: String = "",
        avatarUri: String? = null,
        displayName: String = "",
        isHost: Boolean = false
    ) {
        if (userId.isNotBlank()) this.selfUserId = userId
        if (avatarUri != null) this.selfAvatarUri = avatarUri
        if (displayName.isNotBlank()) this.selfDisplayName = displayName
        this.selfIsHost = isHost
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChatViewHolder {
        val binding = ItemChatMessageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ChatViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ChatViewHolder, position: Int) {
        holder.bind(items[position], selfUserId)
    }

    override fun getItemCount(): Int = items.size

    inner class ChatViewHolder(val binding: ItemChatMessageBinding) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ChatMessage, currentUserId: String) {
            val isMine = item.senderId == currentUserId
            val timeString = timeFormatter.format(Date(item.createdAt))

            if (isMine) {
                binding.rightMessageLayout.visibility = android.view.View.VISIBLE
                binding.leftMessageLayout.visibility = android.view.View.GONE
                binding.rightMessage.text = item.text
                binding.rightTime.text = timeString
                val ownLabel = selfDisplayName.ifBlank { "You" }
                binding.rightSender.text = if (selfIsHost) "$ownLabel [Host]" else ownLabel
                selfAvatarUri?.let {
                    binding.rightAvatar.load(it) { transformations(CircleCropTransformation()) }
                }
            } else {
                binding.rightMessageLayout.visibility = android.view.View.GONE
                binding.leftMessageLayout.visibility = android.view.View.VISIBLE
                binding.leftMessage.text = item.text
                binding.leftTime.text = timeString

                val hostSuffix = if (item.isHost) " [Host]" else ""
                binding.leftSender.text = "${item.senderLabel}$hostSuffix"
                item.profilePhotoUri?.let {
                    binding.leftAvatar.load(it) { transformations(CircleCropTransformation()) }
                }
            }

            // Audio Logic
            val audioContainer = if (isMine) binding.rightAudioContainer else binding.leftAudioContainer
            val playButton = if (isMine) binding.rightPlayPauseButton else binding.leftPlayPauseButton
            val seekBar = if (isMine) binding.rightAudioSeekBar else binding.leftAudioSeekBar
            val durationText = if (isMine) binding.rightAudioDuration else binding.leftAudioDuration

            if (!item.audioBase64.isNullOrEmpty()) {
                audioContainer.visibility = android.view.View.VISIBLE
                durationText.text = "${item.audioDurationSecs ?: 0}s"
                
                if (playingMsgId == item.id) {
                    currentActiveHolder = this
                    updateUIForPlaying(playButton, seekBar)
                } else {
                    playButton.setImageResource(android.R.drawable.ic_media_play)
                    seekBar.progress = 0
                }

                playButton.setOnClickListener {
                    handleAudioClick(item, playButton, seekBar)
                }

                seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser && playingMsgId == item.id) {
                            mediaPlayer?.seekTo(progress)
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })

                if (item.text.isBlank()) {
                    if (isMine) binding.rightMessage.visibility = android.view.View.GONE
                    else binding.leftMessage.visibility = android.view.View.GONE
                }
            } else {
                audioContainer.visibility = android.view.View.GONE
                if (isMine) binding.rightMessage.visibility = android.view.View.VISIBLE
                else binding.leftMessage.visibility = android.view.View.VISIBLE
            }
        }
        
        private fun updateUIForPlaying(playButton: ImageButton, seekBar: SeekBar) {
            if (mediaPlayer?.isPlaying == true) {
                playButton.setImageResource(android.R.drawable.ic_media_pause)
                startPulsingAnimation(playButton)
            } else {
                playButton.setImageResource(android.R.drawable.ic_media_play)
                playButton.clearAnimation()
            }
            mediaPlayer?.let {
                seekBar.max = it.duration
                seekBar.progress = it.currentPosition
            }
        }

        private fun startPulsingAnimation(view: android.view.View) {
            val anim = android.view.animation.AlphaAnimation(1f, 0.5f).apply {
                duration = 500
                repeatMode = android.view.animation.Animation.REVERSE
                repeatCount = android.view.animation.Animation.INFINITE
            }
            view.startAnimation(anim)
        }
    }

    private fun handleAudioClick(item: ChatMessage, playButton: ImageButton, seekBar: SeekBar) {
        if (playingMsgId == item.id) {
            // Already active, toggle play/pause
            mediaPlayer?.let {
                if (it.isPlaying) {
                    it.pause()
                    playButton.setImageResource(android.R.drawable.ic_media_play)
                    stopProgressUpdate()
                } else {
                    it.start()
                    playButton.setImageResource(android.R.drawable.ic_media_pause)
                    startProgressUpdate()
                }
            }
        } else {
            // Start new playback
            resetPreviousPlayback()
            playingMsgId = item.id
            playAudioBase64(item.audioBase64!!, playButton.context, seekBar, playButton)
        }
    }

    private fun resetPreviousPlayback() {
        stopProgressUpdate()
        mediaPlayer?.release()
        mediaPlayer = null
        playingMsgId = null
        notifyDataSetChanged() // Reset icons and seekbars for others
    }

    private fun startProgressUpdate() {
        progressRunnable = object : Runnable {
            override fun run() {
                mediaPlayer?.let { mp ->
                    if (mp.isPlaying) {
                        currentActiveHolder?.let { holder ->
                            // Use binding instead of tag for safety
                            val isStillVisible = holder.binding.rightAudioContainer.visibility == android.view.View.VISIBLE ||
                                               holder.binding.leftAudioContainer.visibility == android.view.View.VISIBLE
                            if (isStillVisible) {
                                val activeSeekBar = if (holder.binding.rightAudioContainer.visibility == android.view.View.VISIBLE) 
                                    holder.binding.rightAudioSeekBar else holder.binding.leftAudioSeekBar
                                activeSeekBar.progress = mp.currentPosition
                            }
                        }
                    }
                }
                handler.postDelayed(this, 100)
            }
        }
        handler.post(progressRunnable!!)
    }

    private fun stopProgressUpdate() {
        progressRunnable?.let { handler.removeCallbacks(it) }
    }

    private fun playAudioBase64(base64: String, context: android.content.Context, seekBar: SeekBar, playButton: ImageButton) {
        try {
            val audioBytes = Base64.decode(base64, Base64.NO_WRAP)
            val tempFile = File.createTempFile("voice_note", ".m4a", context.cacheDir)
            tempFile.deleteOnExit()
            FileOutputStream(tempFile).use { it.write(audioBytes) }
            
            mediaPlayer = MediaPlayer().apply {
                setDataSource(tempFile.absolutePath)
                setAudioAttributes(AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build())
                setOnPreparedListener { 
                    it.start()
                    playButton.setImageResource(android.R.drawable.ic_media_pause)
                    seekBar.max = it.duration
                    startProgressUpdate()
                }
                setOnCompletionListener { 
                    it.release()
                    tempFile.delete()
                    mediaPlayer = null
                    playingMsgId = null
                    playButton.setImageResource(android.R.drawable.ic_media_play)
                    seekBar.progress = 0
                    stopProgressUpdate()
                }
                setOnErrorListener { mp, _, _ ->
                    mp.release()
                    tempFile.delete()
                    mediaPlayer = null
                    playingMsgId = null
                    stopProgressUpdate()
                    true
                }
                prepareAsync()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
