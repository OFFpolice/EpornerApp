package com.offpolice.eporner

import android.view.View
import android.widget.TextView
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
    fun `launch MainActivity displays version badge and opens player modal`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity)

        val versionText = activity.findViewById<TextView>(R.id.settingsCurrentVersionText)
        assertNotNull(versionText)
        assertEquals("v${BuildConfig.VERSION_NAME}", versionText.text.toString())

        val updateRow = activity.findViewById<View>(R.id.updateSettingRow)
        assertNotNull(updateRow)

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
    }
}
