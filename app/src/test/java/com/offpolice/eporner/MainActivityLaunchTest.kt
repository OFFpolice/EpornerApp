package com.offpolice.eporner

import android.view.View
import com.offpolice.eporner.model.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MainActivityLaunchTest {

    @Test
    fun `launch MainActivity and open player modal`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity)

        val modalFeedRv = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.modalFeedRecyclerView)
        assertNotNull(modalFeedRv)

        // Invoke openPlayer via reflection to simulate clicking a video card
        val video = Video(
            title = "Test Video Title",
            embed = "https://www.eporner.com/embed/123/",
            url = "https://www.eporner.com/video-123/test/",
            lengthMin = "10:14"
        )
        val openPlayerMethod = MainActivity::class.java.getDeclaredMethod("openPlayer", Video::class.java)
        openPlayerMethod.isAccessible = true
        openPlayerMethod.invoke(activity, video)

        val modalOverlay = activity.findViewById<View>(R.id.modalOverlay)
        assertEquals(View.VISIBLE, modalOverlay.visibility)

        // Force measure & layout of modalOverlay
        modalOverlay.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
        )
        modalOverlay.layout(0, 0, 1080, 1920)

        val titleArea = activity.findViewById<View>(R.id.modalTitleClickableArea)
        val actionsContainer = activity.findViewById<View>(R.id.modalActionsContainer)
        assertNotNull(titleArea)
        assertNotNull(actionsContainer)
        assertEquals(View.GONE, actionsContainer.visibility)

        titleArea.performClick()
        assertEquals(View.VISIBLE, actionsContainer.visibility)

        titleArea.performClick()
        assertEquals(View.GONE, actionsContainer.visibility)
    }
}
