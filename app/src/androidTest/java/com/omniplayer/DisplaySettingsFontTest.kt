package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.core.DisplaySettings
import com.omniplayer.core.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DisplaySettingsFontTest {
    private val c get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun fontsLoadAndCustomScalePersists() {
                val prefs=SettingsStore.prefs(c)
                val widths=listOf("黑体","宋体","楷体").map { name ->
                    prefs.edit().putString("font-face",name).commit()
                    val p=android.graphics.Paint();p.typeface=DisplaySettings.typeface(c);p.textSize=32f;p.measureText("视频播放测试 ABC 123")
                }
                assertTrue(widths.distinct().size>=2)
                for(scale in listOf(.85f,1f,1.15f,1.3f,1.47f)) {prefs.edit().putFloat("font-scale",scale).commit();assertEquals(scale,DisplaySettings.scale(c),.001f)}
                prefs.edit().putString("font-face","黑体").putFloat("font-scale",1f).commit()
            }
}
