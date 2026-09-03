package com.offpolice.eporner.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.offpolice.eporner.R
import com.offpolice.eporner.databinding.ItemVideoBinding
import com.offpolice.eporner.model.Video

class VideoAdapter(
    private val isFavoriteCheck: (video: Video) -> Boolean,
    private val onFavoriteClick: (video: Video) -> Unit,
    private val onPlayClick: (video: Video) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val TYPE_ITEM = 0
        private const val TYPE_FOOTER = 1
    }

    private val videosList = mutableListOf<Video>()
    private var isLoaderVisible = false
    private var isEndVisible = false
    private var endMessageText = ""

    fun setVideos(videos: List<Video>) {
        videosList.clear()
        videosList.addAll(videos)
        notifyDataSetChanged()
    }

    fun addVideos(videos: List<Video>) {
        val startPosition = videosList.size
        videosList.addAll(videos)
        notifyItemRangeInserted(startPosition, videos.size)
    }

    fun getAllUrls(): Set<String> {
        return videosList.mapNotNull { it.url }.toSet()
    }

    fun containsUrl(url: String?): Boolean {
        if (url.isNullOrEmpty()) return false
        return videosList.any { it.url == url }
    }

    fun clear() {
        videosList.clear()
        isLoaderVisible = false
        isEndVisible = false
        notifyDataSetChanged()
    }

    fun showLoader(show: Boolean) {
        if (isLoaderVisible != show) {
            isLoaderVisible = show
            notifyDataSetChanged()
        }
    }

    fun showEndMessage(show: Boolean, message: String = "") {
        if (isEndVisible != show || (show && endMessageText != message)) {
            isEndVisible = show
            if (show) {
                endMessageText = message
            }
            notifyDataSetChanged()
        }
    }

    override fun getItemViewType(position: Int): Int {
        return if (position == videosList.size) {
            TYPE_FOOTER
        } else {
            TYPE_ITEM
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_FOOTER) {
            val view = inflater.inflate(R.layout.item_list_footer, parent, false)
            FooterViewHolder(view)
        } else {
            val binding = ItemVideoBinding.inflate(inflater, parent, false)
            VideoViewHolder(binding)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is VideoViewHolder) {
            holder.bind(videosList[position])
        } else if (holder is FooterViewHolder) {
            holder.bind()
        }
    }

    override fun getItemCount(): Int {
        return if (isLoaderVisible || isEndVisible) {
            videosList.size + 1
        } else {
            videosList.size
        }
    }

    inner class FooterViewHolder(view: android.view.View) : RecyclerView.ViewHolder(view) {
        private val progressBar: android.widget.ProgressBar = view.findViewById(R.id.footerProgressBar)
        private val endMessageTv: android.widget.TextView = view.findViewById(R.id.footerEndMessage)

        fun bind() {
            if (isLoaderVisible) {
                progressBar.visibility = android.view.View.VISIBLE
                endMessageTv.visibility = android.view.View.GONE
            } else if (isEndVisible) {
                progressBar.visibility = android.view.View.GONE
                endMessageTv.visibility = android.view.View.VISIBLE
                endMessageTv.text = endMessageText
            } else {
                progressBar.visibility = android.view.View.GONE
                endMessageTv.visibility = android.view.View.GONE
            }
        }
    }

    inner class VideoViewHolder(private val binding: ItemVideoBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(video: Video) {
            binding.videoTitle.text = video.getFormattedTitle()

            val thumbSrc = video.thumbs?.firstOrNull()?.src
            if (!thumbSrc.isNullOrEmpty()) {
                binding.videoThumb.load(thumbSrc) {
                    crossfade(true)
                }
            } else {
                binding.videoThumb.setImageDrawable(null)
            }

            binding.root.setOnClickListener {
                onPlayClick(video)
            }

            val durationText = video.getFormattedDuration()
            if (durationText.isNotEmpty()) {
                binding.videoDuration.text = durationText
                binding.videoDuration.visibility = android.view.View.VISIBLE
            } else {
                binding.videoDuration.visibility = android.view.View.GONE
            }

            // Bind Quick Favorite Button State and Clicks
            val isFav = isFavoriteCheck(video)
            if (isFav) {
                binding.btnQuickFavorite.imageTintList = android.content.res.ColorStateList.valueOf(
                    binding.root.context.resources.getColor(R.color.brand_red, binding.root.context.theme)
                )
                binding.btnQuickFavorite.imageAlpha = 255
            } else {
                binding.btnQuickFavorite.imageTintList = android.content.res.ColorStateList.valueOf(
                    binding.root.context.resources.getColor(R.color.white, binding.root.context.theme)
                )
                binding.btnQuickFavorite.imageAlpha = 150
            }

            binding.btnQuickFavorite.setOnClickListener {
                onFavoriteClick(video)
            }
        }
    }
}

