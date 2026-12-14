package org.telegram.chagram.glass

import android.content.Context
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

/**
 * The library's liquid bottom bar (container and selection lens, after LiquidBottomTabs) behind
 * Telegram's own tab views, which keep their icons, counters and long press menus.
 */
class LiquidTabsView(
    context: Context,
    source: GlassSource,
    root: View,
    private val tabs: View
) : LiquidSourceView(context, source, root) {

    private var barLeft by mutableFloatStateOf(0f)
    private var barTop by mutableFloatStateOf(0f)
    private var barWidth by mutableFloatStateOf(0f)
    private var barHeight by mutableFloatStateOf(0f)
    private var lensLeft by mutableFloatStateOf(0f)
    private var lensWidth by mutableFloatStateOf(0f)
    private var containerColor by mutableStateOf(Color.White.copy(0.4f))

    /** Left and width of the selected tab inside the bar, filled by the owner on every frame. */
    fun interface Selection {
        fun get(out: FloatArray)
    }

    private var selection: Selection? = null
    private var inset = 0f
    private val out = FloatArray(2)

    fun setSelection(selection: Selection, inset: Float) {
        this.selection = selection
        this.inset = inset
    }

    fun setContainerColor(color: Int) {
        containerColor = Color(color).copy(alpha = 0.4f)
    }

    override fun onFrame() {
        if (alpha != tabs.alpha) alpha = tabs.alpha
        if (visibility != tabs.visibility) visibility = tabs.visibility
        barLeft = tabs.left + tabs.translationX + inset
        barTop = tabs.top + tabs.translationY + inset
        barWidth = tabs.width - inset * 2
        barHeight = tabs.height - inset * 2
        selection?.let {
            it.get(out)
            lensLeft = out[0]
            lensWidth = out[1]
        }
    }

    @Composable
    override fun Content() {
        val backdrop = remember { backdrop() }
        val density = LocalDensity.current
        Box(Modifier.fillMaxSize()) {
            if (barWidth <= 0f || barHeight <= 0f) return@Box
            Box(
                Modifier
                    .offset { IntOffset(barLeft.roundToInt(), barTop.roundToInt()) }
                    .size(with(density) { barWidth.toDp() }, with(density) { barHeight.toDp() })
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { Capsule() },
                        effects = {
                            vibrancy()
                            blur(8f.dp.toPx())
                            lens(24f.dp.toPx(), 24f.dp.toPx())
                        },
                        onDrawSurface = { drawRect(containerColor) }
                    )
            )
            if (lensWidth > 0f) {
                Box(
                    Modifier
                        .offset { IntOffset((tabs.left + tabs.translationX + lensLeft).roundToInt(), (barTop + 4.dp.toPx()).roundToInt()) }
                        .size(with(density) { lensWidth.toDp() }, with(density) { barHeight.toDp() } - 8.dp)
                        .drawBackdrop(
                            backdrop = backdrop,
                            shape = { Capsule() },
                            effects = { lens(10f.dp.toPx(), 14f.dp.toPx(), chromaticAberration = true) },
                            onDrawSurface = { drawRect(Color.Gray.copy(0.14f)) }
                        )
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
class LiquidSliderView(context: Context) : LiquidComposeView(context) {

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
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
            LiquidSlider(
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
