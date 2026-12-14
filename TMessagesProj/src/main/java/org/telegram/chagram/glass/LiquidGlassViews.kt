package org.telegram.chagram.glass

import android.content.Context
import org.telegram.ui.ActionBar.Theme
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.key
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Canvas
import android.view.ViewGroup
import android.view.MotionEvent
import android.view.GestureDetector
import android.content.res.Configuration
import android.content.ContextWrapper
import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.shapes.Capsule
import org.telegram.messenger.LiteMode
import org.telegram.utils.glass.source.GlassSource
import kotlin.math.roundToInt

object LiquidGlass {
    /** The library's lens needs Android 13; below it, or with the effect off, Telegram's own views stay. */
    @JvmStatic
    fun isAvailable(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 33 && LiteMode.isEnabled(LiteMode.FLAG_LIQUID_GLASS) && findActivity(context) != null

    internal fun findActivity(context: Context): ComponentActivity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is ComponentActivity) return current
            current = current.baseContext
        }
        return null
    }
}

/** A ComposeView that also works inside Telegram's dialog and overlay windows. */
abstract class LiquidComposeView(context: Context) : AbstractComposeView(context) {

    override fun onAttachedToWindow() {
        val activity = LiquidGlass.findActivity(context)
        if (activity != null) {
            val root: View = rootView
            if (root.findViewTreeLifecycleOwner() == null) root.setViewTreeLifecycleOwner(activity)
            if (root.findViewTreeSavedStateRegistryOwner() == null) root.setViewTreeSavedStateRegistryOwner(activity)
        }
        super.onAttachedToWindow()
    }
}

/** What Telegram already records for its own glass, used as the backdrop of the library's effects. */
private class GlassSourceBackdrop(
    private val source: GlassSource,
    private val root: View,
    private val host: View,
    private val tick: () -> Int
) : Backdrop {

    override val isCoordinatesDependent: Boolean = true

    private val hostLocation = IntArray(2)
    private val rootLocation = IntArray(2)

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?
    ) {
        val position = coordinates?.takeIf { it.isAttached }?.positionInRoot() ?: return
        tick() // redraw when the host moved
        host.getLocationInWindow(hostLocation)
        root.getLocationInWindow(rootLocation)
        val x = hostLocation[0] - rootLocation[0] + position.x
        val y = hostLocation[1] - rootLocation[1] + position.y
        val outset = 32.dp.toPx()
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            if (native.isHardwareAccelerated) {
                native.save()
                native.translate(-x, -y)
                source.draw(native, x - outset, y - outset, x + size.width + outset, y + size.height + outset)
                native.restore()
            }
        }
    }
}

/** Base of the glass drawn behind a Telegram view: tracks its own movement, as Compose cannot see it. */
abstract class LiquidSourceView(
    context: Context,
    private val source: GlassSource,
    private val root: View
) : LiquidComposeView(context) {

    private var tick by mutableIntStateOf(0)
    private val location = IntArray(2)
    private var lastX = 0
    private var lastY = 0

    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        onFrame()
        getLocationInWindow(location)
        if (location[0] != lastX || location[1] != lastY) {
            lastX = location[0]
            lastY = location[1]
            tick++
        }
        true
    }

    protected open fun onFrame() {}

    protected fun backdrop(): Backdrop = GlassSourceBackdrop(source, root, this) { tick }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(preDraw)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(preDraw)
        super.onDetachedFromWindow()
    }
}

/** Follows the theme picked in Telegram, which the catalog's components ask the configuration about. */
@Composable
private fun TelegramTheme(content: @Composable () -> Unit) {
    val current = LocalConfiguration.current
    val night = if (Theme.isCurrentThemeDark()) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    val configuration = Configuration(current).apply {
        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
    }
    CompositionLocalProvider(LocalConfiguration provides configuration, content = content)
}

/**
 * The catalog's LiquidBottomTabs, unchanged, with Telegram's tab views drawn as its tab contents:
 * icons and counters are part of the glass layers, as in the library. The real views stay
 * underneath, not drawing, and receive the clicks.
 */
class LiquidTabsView(
    context: Context,
    source: GlassSource,
    root: View,
    private val tabs: ViewGroup
) : LiquidSourceView(context, source, root) {

    fun interface Selection {
        fun get(): View?
    }

    private var selection: Selection = Selection { null }
    private var inset = 0f

    private var barLeft by mutableFloatStateOf(0f)
    private var barTop by mutableFloatStateOf(0f)
    private var barWidth by mutableFloatStateOf(0f)
    private var barHeight by mutableFloatStateOf(0f)
    private var items by mutableStateOf<List<View>>(emptyList())
    private var selected by mutableIntStateOf(0)
    private var redraw by mutableIntStateOf(0)
    private var downOnSelected = false

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            items.getOrNull(selected)?.performClick()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            items.getOrNull(selected)?.performLongClick()
        }
    })

    fun setSelection(selection: Selection, inset: Float) {
        this.selection = selection
        this.inset = inset
    }

    /** Something inside the tabs changed (counter, animated icon). */
    fun refresh() {
        redraw++
    }

    // the lens covers the selected tab: keep its own tap (scroll up) and long press
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val tab = items.getOrNull(selected)
            downOnSelected = false
            if (tab != null) {
                val x = event.x - tabs.left - tabs.translationX - tab.left
                val y = event.y - barTop
                downOnSelected = x >= 0 && x < tab.width && y >= 0 && y < barHeight
            }
        }
        if (downOnSelected) gestures.onTouchEvent(event)
        return super.dispatchTouchEvent(event) || downOnSelected
    }

    override fun onFrame() {
        if (alpha != tabs.alpha) alpha = tabs.alpha
        if (visibility != tabs.visibility) visibility = tabs.visibility
        barLeft = tabs.left + tabs.translationX + inset
        barTop = tabs.top + tabs.translationY + inset
        barWidth = tabs.width - inset * 2
        barHeight = tabs.height - inset * 2
        val visible = (0 until tabs.childCount).map { tabs.getChildAt(it) }.filter { it.visibility == View.VISIBLE }
        if (visible != items) items = visible
        val index = visible.indexOf(selection.get())
        if (index >= 0) selected = index
    }

    @Composable
    override fun Content() {
        val backdrop = remember { backdrop() }
        val density = LocalDensity.current
        TelegramTheme {
            Box(Modifier.fillMaxSize()) {
                val list = items
                if (barWidth <= 0f || barHeight <= 0f || list.isEmpty()) return@Box
                val top = barTop + barHeight / 2f - with(density) { 32.dp.toPx() }
                key(list.size) {
                    LiquidBottomTabs(
                        selectedTabIndex = remember { { selected } },
                        onTabSelected = { index ->
                            if (index != selected) items.getOrNull(index)?.performClick()
                        },
                        backdrop = backdrop,
                        tabsCount = list.size,
                        modifier = Modifier
                            .offset { IntOffset(barLeft.roundToInt(), top.roundToInt()) }
                            .width(with(density) { barWidth.toDp() })
                    ) {
                        list.indices.forEach { index ->
                            LiquidBottomTab(
                                onClick = { items.getOrNull(index)?.performClick() },
                                onLongClick = { items.getOrNull(index)?.performLongClick() }
                            ) {
                                Canvas(Modifier.fillMaxSize()) {
                                    redraw
                                    val tab = items.getOrNull(index) ?: return@Canvas
                                    drawIntoCanvas { canvas ->
                                        val native = canvas.nativeCanvas
                                        native.save()
                                        native.translate((size.width - tab.width) / 2f, (size.height - tab.height) / 2f)
                                        tab.draw(native)
                                        native.restore()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The catalog's LiquidToggle for Telegram's Switch. */
class LiquidToggleView(context: Context) : LiquidComposeView(context) {

    private var toggleChecked by mutableStateOf(false)
    private var toggleHeld by mutableStateOf(false)

    fun setChecked(value: Boolean) {
        toggleChecked = value
    }

    fun setHeld(value: Boolean) {
        toggleHeld = value
    }

    // the row decides about taps, the switch only shows them
    override fun dispatchTouchEvent(event: MotionEvent): Boolean = false

    @Composable
    override fun Content() {
        TelegramTheme {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LiquidToggle(
                    selected = remember { { toggleChecked } },
                    onSelect = {},
                    backdrop = emptyBackdrop(),
                    held = remember { { toggleHeld } }
                )
            }
        }
    }
}

/** The library's liquid glass button surface, tinted, behind a floating action button. */
class LiquidButtonSurface(
    context: Context,
    source: GlassSource,
    root: View
) : LiquidSourceView(context, source, root) {

    private var tint by mutableStateOf(Color.Transparent)

    fun setTint(color: Int) {
        tint = Color(color)
    }

    @Composable
    override fun Content() {
        val backdrop = remember { backdrop() }
        Box(
            Modifier
                .fillMaxSize()
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { Capsule() },
                    effects = {
                        vibrancy()
                        blur(2f.dp.toPx())
                        lens(12f.dp.toPx(), 24f.dp.toPx())
                    },
                    onDrawSurface = {
                        drawRect(tint, blendMode = BlendMode.Hue)
                        drawRect(tint.copy(alpha = 0.75f))
                    }
                )
        )
    }
}

/** The library's LiquidSlider, for the camera zoom. */
class LiquidSliderView(context: Context, private val onCamera: Boolean) : LiquidComposeView(context) {

    fun interface Listener {
        fun onValueChange(value: Float)
    }

    private var sliderValue by mutableFloatStateOf(0f)
    private var listener: Listener? = null

    fun setListener(listener: Listener) {
        this.listener = listener
    }

    fun setValue(value: Float) {
        sliderValue = value
    }

    @Composable
    override fun Content() {
        TelegramTheme {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
            LiquidSlider(
                onCamera = onCamera,
                value = { sliderValue },
                onValueChange = {
                    sliderValue = it
                    listener?.onValueChange(it)
                },
                valueRange = 0f..1f,
                visibilityThreshold = 0.001f,
                backdrop = emptyBackdrop(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
            )
        }
        }
    }
}
