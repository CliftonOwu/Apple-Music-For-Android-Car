package com.applemusicktv.ui.navigation

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.applemusicktv.ui.components.UiMotion
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pixel guard for the ghost report: while one page replaces another, exactly one of the two may
 * have ink on screen. The old behaviour crossfaded them, so both were visible for the whole
 * animation and the outgoing artwork/titles read as an afterimage.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class,qualifiers="w960dp-h540dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsPageFadeTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private lateinit var nav:NavHostController
    private fun mount(motion:UiMotion=UiMotion()) {
        compose.mainClock.autoAdvance=false
        compose.setContent {
            nav=rememberNavController()
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                NavHost(nav,startDestination="library",
                    enterTransition={ BrowsingPageMotion.enter(initialState.destination.route,targetState.destination.route,motion) },
                    exitTransition={ BrowsingPageMotion.exit(initialState.destination.route,targetState.destination.route,motion) },
                    popEnterTransition={ BrowsingPageMotion.enter(initialState.destination.route,targetState.destination.route,motion) },
                    popExitTransition={ BrowsingPageMotion.exit(initialState.destination.route,targetState.destination.route,motion) }) {
                    composable("library") { Box(Modifier.fillMaxSize().background(Color.Red)) }
                    composable("dev_menu") { Box(Modifier.fillMaxSize().background(Color.Blue)) }
                }
            }
        }
        tick(500)
    }
    private fun tick(ms:Long) {
        compose.runOnIdle { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(ms);compose.waitForIdle()
    }
    private fun color():Int {
        var color=0
        compose.runOnIdle {
            val view=compose.activity.findViewById<android.view.View>(android.R.id.content)
            val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap));color=bitmap.getPixel(view.width/2,view.height/2)
        }
        return color
    }
    private fun red(c:Int)=android.graphics.Color.red(c)
    private fun blue(c:Int)=android.graphics.Color.blue(c)

    @Test fun theOldPageIsGoneBeforeTheNewOnePaints() {
        mount()
        compose.runOnIdle {nav.navigate("dev_menu")}
        tick(45)
        val early=color()
        assertTrue("outgoing page still visible",red(early)>0)
        assertEquals("incoming page must not paint yet",0,blue(early))
        tick(75) // past the 90ms exit, before the enter carries real weight
        val gap=color()
        assertEquals("outgoing page is gone",0,red(gap))
        assertTrue("nothing of the incoming page yet",blue(gap)<24)
        tick(45)
        val late=color()
        assertEquals("old page must not linger",0,red(late))
        assertTrue("incoming page visible",blue(late)>60)
        tick(120)
        assertEquals(android.graphics.Color.BLUE,color())

        compose.runOnIdle {nav.popBackStack()}
        tick(45)
        val backEarly=color()
        assertEquals("outgoing settings page gone",0,red(backEarly))
        assertTrue(blue(backEarly)>0)
        tick(75)
        assertEquals("no settings ghost over the library page",0,blue(color()))
        tick(180)
        assertEquals(android.graphics.Color.RED,color())
    }
    @Test fun disabledMotionStillSwitchesWithoutDelay() {
        mount(UiMotion(enabled=false))
        compose.runOnIdle { nav.navigate("dev_menu") };tick(96)
        assertEquals(android.graphics.Color.BLUE,color())
        compose.runOnIdle { nav.popBackStack() };tick(96)
        assertEquals(android.graphics.Color.RED,color())
    }
}
