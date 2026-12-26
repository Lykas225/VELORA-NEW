package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;

/** The VELORA wordmark with a small connection dot; replaces the stock Telegram logo in headers. */
public class VeloraLogoDrawable extends Drawable {

    private static final String TEXT = "VELORA";

    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int textSize;
    private final int textWidth;
    private final int width;
    private final int height;

    public VeloraLogoDrawable(int textSizePx) {
        textSize = textSizePx;
        textPaint.setColor(0xFFFFFFFF); // tinted by the color filter the header applies
        textPaint.setTypeface(AndroidUtilities.bold());
        textPaint.setTextSize(textSize);
        textPaint.setLetterSpacing(0.07f);
        textWidth = (int) Math.ceil(textPaint.measureText(TEXT));
        width = textWidth + dp(14);
        height = (int) (textSize * 1.25f);
    }

    private int dotColor() {
        try {
            final int state = ConnectionsManager.getInstance(UserConfig.selectedAccount).getConnectionState();
            if (state == ConnectionsManager.ConnectionStateConnected) {
                final boolean tunnel = !"напрямую".equals(org.telegram.messenger.VeloraRoute.routeKind());
                return tunnel ? 0xFF22D3EE : 0xFF34D399; // cyan: through a tunnel, green: direct
            }
            if (state == ConnectionsManager.ConnectionStateWaitingForNetwork) {
                return 0xFFF87171;
            }
            return 0xFFFBBF24;
        } catch (Throwable e) {
            return 0xFF9CA3AF;
        }
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        final int left = getBounds().left;
        final int top = getBounds().top;
        final float baseline = top + textSize * 1.0f;
        canvas.drawText(TEXT, left, baseline, textPaint);
        dotPaint.setColor(dotColor());
        canvas.drawCircle(left + textWidth + dp(8), baseline - textSize * 0.62f, dp(3), dotPaint);
    }

    @Override
    public int getIntrinsicWidth() {
        return width;
    }

    @Override
    public int getIntrinsicHeight() {
        return height;
    }

    @Override
    public void setAlpha(int alpha) {
        textPaint.setAlpha(alpha);
        dotPaint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        textPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
