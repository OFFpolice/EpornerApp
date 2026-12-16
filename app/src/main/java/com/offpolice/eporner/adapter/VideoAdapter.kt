package com.offpolice.eporner.adapter

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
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
        const val TYPE_ITEM = 0
        const val TYPE_FOOTER = 1
        const val TYPE_SKELETON = 2

        const val PAYLOAD_FAVORITE = "PAYLOAD_FAVORITE"

        private val PLACEHOLDER_DRAWABLE = ColorDrawable(0xFF1E1E1E.toInt())
        private var cachedFavTint: ColorStateList? = null
        private var cachedUnfavTint: ColorStateList? = null

        private fun getFavTint(context: android.content.Context): ColorStateList {
            return cachedFavTint ?: ColorStateList.valueOf(
                ContextCompat.getColor(context, R.color.brand_red)
            ).also { cachedFavTint = it }
        }

        private fun getUnfavTint(context: android.content.Context): ColorStateList {
            return cachedUnfavTint ?: ColorStateList.valueOf(
                ContextCompat.getColor(context, R.color.white)
            ).also { cachedUnfavTint = it }
        }
    }

    private val videosList = mutableListOf<Video>()
    private var isSkeletonVisible = false
    private var skeletonCount = 0
    private var isLoaderVisible = false
    private var isEndVisible = false
    private var endMessageText = ""

    fun showSkeleton(count: Int = 4) {
        if (!isSkeletonVisible || skeletonCount != count) {
            isSkeletonVisible = true
            skeletonCount = count
            isLoaderVisible = false
            isEndVisible = false
            notifyDataSetChanged()
        }
    }

    fun hideSkeleton() {
        if (isSkeletonVisible) {
            isSkeletonVisible = false
            skeletonCount = 0
            notifyDataSetChanged()
        }
    }

    fun isShowingSkeleton(): Boolean = isSkeletonVisible

    private class VideoDiffCallback(
        private val oldList: List<Video>,
        private val newList: List<Video>
    ) : DiffUtil.Callback() {
        override fun getOldListSize(): Int = oldList.size
        override fun getNewListSize(): Int = newList.size

        override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            val old = oldList[oldItemPosition]
            val new = newList[newItemPosition]
            return old.url == new.url
        }

        override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            val old = oldList[oldItemPosition]
            val new = newList[newItemPosition]
            return old.title == new.title &&
                   old.lengthMin == new.lengthMin &&
                   old.lengthSec == new.lengthSec &&
                   old.thumbs?.firstOrNull()?.src == new.thumbs?.firstOrNull()?.src
        }
    }

    fun setVideos(videos: List<Video>) {
        val wasSkeleton = isSkeletonVisible
        isSkeletonVisible = false
        skeletonCount = 0
        if (wasSkeleton || videosList.isEmpty()) {
            videosList.clear()
            videosList.addAll(videos)
            notifyDataSetChanged()
        } else {
            val oldList = ArrayList(videosList)
            val diffResult = DiffUtil.calculateDiff(VideoDiffCallback(oldList, videos))
            videosList.clear()
            videosList.addAll(videos)
            diffResult.dispatchUpdatesTo(this)
        }
    }

    fun addVideos(videos: List<Video>) {
        val startPosition = videosList.size
        videosList.addAll(videos)
        notifyItemRangeInserted(startPosition, videos.size)
    }

    fun insertVideo(index: Int, video: Video) {
        val safeIndex = index.coerceIn(0, videosList.size)
        videosList.add(safeIndex, video)
        notifyItemInserted(safeIndex)
    }

    fun removeVideo(video: Video): Int {
        val index = videosList.indexOfFirst { it.url == video.url }
        if (index != -1) {
            videosList.removeAt(index)
            notifyItemRemoved(index)
        }
        return index
    }

    fun notifyFavoriteStateChanged(url: String?) {
        if (url.isNullOrEmpty()) return
        val index = videosList.indexOfFirst { it.url == url }
        if (index != -1) {
            notifyItemChanged(index, PAYLOAD_FAVORITE)
        }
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
        isSkeletonVisible = false
        skeletonCount = 0
        isLoaderVisible = false
        isEndVisible = false
        notifyDataSetChanged()
    }

    fun showLoader(show: Boolean) {
        if (isLoaderVisible != show && !isSkeletonVisible) {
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
        if (isSkeletonVisible) {
            return TYPE_SKELETON
        }
        return if (position == videosList.size) {
            TYPE_FOOTER
        } else {
            TYPE_ITEM
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_SKELETON -> {
                val view = inflater.inflate(R.layout.item_video_skeleton, parent, false)
                SkeletonViewHolder(view)
            }
            TYPE_FOOTER -> {
                val view = inflater.inflate(R.layout.item_list_footer, parent, false)
                FooterViewHolder(view)
            }
            else -> {
                val binding = ItemVideoBinding.inflate(inflater, parent, false)
                VideoViewHolder(binding)
            }
        }
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.isNotEmpty() && payloads.contains(PAYLOAD_FAVORITE) && holder is VideoViewHolder) {
            holder.bindFavorite(videosList[position])
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is VideoViewHolder -> holder.bind(videosList[position])
            is FooterViewHolder -> holder.bind()
            is SkeletonViewHolder -> holder.bind()
        }
    }

    override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
        super.onViewAttachedToWindow(holder)
        if (holder is SkeletonViewHolder) {
            holder.startPulse()
        }
    }

    override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
        super.onViewDetachedFromWindow(holder)
        if (holder is SkeletonViewHolder) {
            holder.stopPulse()
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        if (holder is SkeletonViewHolder) {
            holder.stopPulse()
        }
    }

    override fun getItemCount(): Int {
        if (isSkeletonVisible) {
            return skeletonCount
        }
        return if (isLoaderVisible || isEndVisible) {
            videosList.size + 1
        } else {
            videosList.size
        }
    }

    inner class SkeletonViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val pulseViews = listOfNotNull(
            itemView.findViewById<View>(R.id.skeletonThumb),
            itemView.findViewById<View>(R.id.skeletonBadge),
            itemView.findViewById<View>(R.id.skeletonLine1),
            itemView.findViewById<View>(R.id.skeletonLine2)
        )
        private var animator: ValueAnimator? = null

        fun bind() {
            startPulse()
        }

        fun startPulse() {
            if (animator?.isRunning == true) return
            animator?.cancel()
            animator = ValueAnimator.ofFloat(0.4f, 0.9f).apply {
                duration = 850
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { va ->
                    val alpha = va.animatedValue as Float
                    for (v in pulseViews) {
                        v.alpha = alpha
                    }
                }
                start()
            }
        }

        fun stopPulse() {
            animator?.cancel()
            animator = null
        }
    }

    inner class FooterViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val progressBar: android.widget.ProgressBar = view.findViewById(R.id.footerProgressBar)
        private val endMessageTv: android.widget.TextView = view.findViewById(R.id.footerEndMessage)

        fun bind() {
            if (isLoaderVisible) {
                progressBar.visibility = View.VISIBLE
                endMessageTv.visibility = View.GONE
            } else if (isEndVisible) {
                progressBar.visibility = View.GONE
                endMessageTv.visibility = View.VISIBLE
                endMessageTv.text = endMessageText
            } else {
                progressBar.visibility = View.GONE
                endMessageTv.visibility = View.GONE
            }
        }
    }

    inner class VideoViewHolder(private val binding: ItemVideoBinding) :
        RecyclerView.ViewHolder(binding.root) {

        init {
            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION && pos < videosList.size) {
                    onPlayClick(videosList[pos])
                }
            }

            binding.btnQuickFavorite.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION && pos < videosList.size) {
                    val video = videosList[pos]
                    onFavoriteClick(video)
                }
            }
        }

        fun bind(video: Video) {
            binding.videoTitle.text = video.getFormattedTitle()

            val thumbSrc = video.thumbs?.firstOrNull()?.src
            if (!thumbSrc.isNullOrEmpty()) {
                binding.videoThumb.load(thumbSrc) {
                    crossfade(150)
                    placeholder(PLACEHOLDER_DRAWABLE)
                    error(PLACEHOLDER_DRAWABLE)
                }
            } else {
                binding.videoThumb.setImageDrawable(PLACEHOLDER_DRAWABLE)
            }

            val durationText = video.getFormattedDuration()
            if (durationText.isNotEmpty()) {
                binding.videoDuration.text = durationText
                binding.videoDuration.visibility = View.VISIBLE
            } else {
                binding.videoDuration.visibility = View.GONE
            }

            bindFavorite(video)
        }

        fun bindFavorite(video: Video) {
            val isFav = isFavoriteCheck(video)
            val context = binding.root.context
            if (isFav) {
                binding.btnQuickFavorite.imageTintList = getFavTint(context)
                binding.btnQuickFavorite.imageAlpha = 255
            } else {
                binding.btnQuickFavorite.imageTintList = getUnfavTint(context)
                binding.btnQuickFavorite.imageAlpha = 150
            }
        }
    }
}
