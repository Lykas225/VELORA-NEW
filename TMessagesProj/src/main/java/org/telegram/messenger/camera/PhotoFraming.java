package org.telegram.messenger.camera;

import java.util.List;

/** A matched chat camera preview and JPEG. */
final class PhotoFraming {
    final Size preview;
    final Size picture;
    private final Size widePreview;

    private PhotoFraming(Size preview, Size picture, Size widePreview) {
        this.preview = preview;
        this.picture = picture;
        this.widePreview = widePreview;
    }

    static PhotoFraming choose(List<Size> previews, List<Size> pictures, Size widePreview, int targetWidth) {
        // Only replace a standard wide stream. Preserve the existing fallback on unusual cameras.
        if (widePreview.mWidth * 9 != widePreview.mHeight * 16) {
            return null;
        }
        Size preview = chooseFourThreeSize(previews, widePreview.mWidth, widePreview.mWidth);
        if (preview == null) {
            return null;
        }
        Size picture = chooseFourThreeSize(pictures, preview.mWidth, targetWidth);
        return picture == null ? null : new PhotoFraming(preview, picture, widePreview);
    }

    private static Size chooseFourThreeSize(List<Size> sizes, int minWidth, int targetWidth) {
        Size adequate = null;
        Size smaller = null;
        for (Size size : sizes) {
            if (size.mWidth < minWidth || size.mWidth * 3 != size.mHeight * 4) {
                continue;
            }
            if (size.mWidth >= targetWidth) {
                if (adequate == null || size.mWidth < adequate.mWidth) {
                    adequate = size;
                }
            } else if (smaller == null || size.mWidth > smaller.mWidth) {
                smaller = size;
            }
        }
        return adequate != null ? adequate : smaller;
    }

    // Keep the full 4:3 frame within the original video size if the encoder needs a smaller frame.
    Size videoFallbackSize() {
        return new Size(widePreview.mHeight * 4 / 3, widePreview.mHeight);
    }

    static float scale(float width, float height, int frameWidth, int frameHeight, boolean fit, PhotoFraming framing) {
        if (fit) {
            return Math.min(width / frameWidth, height / frameHeight);
        }
        if (framing != null) {
            // The gallery tile still fills its bounds with the original wide framing.
            float longSide = Math.max(frameWidth, frameHeight);
            float shortSide = longSide * framing.widePreview.mHeight / framing.widePreview.mWidth;
            return frameWidth < frameHeight ? Math.max(width / shortSide, height / longSide)
                    : Math.max(width / longSide, height / shortSide);
        }
        return Math.max(width / frameWidth, height / frameHeight);
    }
}
