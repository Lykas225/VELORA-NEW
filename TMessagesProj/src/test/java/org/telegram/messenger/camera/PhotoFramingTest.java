package org.telegram.messenger.camera;

import static java.util.Arrays.asList;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class PhotoFramingTest {
    private static final Size HD = new Size(1280, 720);
    private static final Size PREVIEW = new Size(1280, 960);
    private static final Size JPEG = new Size(1920, 1440);

    @Test
    public void choosesMatchedSizesRegardlessOfListOrder() {
        PhotoFraming frame = PhotoFraming.choose(
                asList(HD, new Size(1440, 1080), PREVIEW),
                asList(new Size(4000, 3000), PREVIEW, new Size(1920, 1080), JPEG), HD, 1920);
        assertSame(PREVIEW, frame.preview);
        assertSame(JPEG, frame.picture);
    }

    @Test
    public void respectsLowerPhotoTargetAndUsesBestSmallerJpegIfNeeded() {
        assertSame(PREVIEW, PhotoFraming.choose(asList(PREVIEW), asList(JPEG, PREVIEW), HD, 1280).picture);
        Size smaller = new Size(1600, 1200);
        assertSame(smaller, PhotoFraming.choose(asList(PREVIEW), asList(PREVIEW, smaller), HD, 1920).picture);
    }

    @Test
    public void preservesOriginalSizesWhenEitherStreamCannotSwitch() {
        assertNull(PhotoFraming.choose(asList(HD), asList(JPEG), HD, 1920));
        assertNull(PhotoFraming.choose(asList(PREVIEW), asList(HD), HD, 1920));
        assertNull(PhotoFraming.choose(asList(new Size(640, 480)), asList(JPEG), HD, 1920));
        assertNull(PhotoFraming.choose(asList(PREVIEW), asList(JPEG), PREVIEW, 1920));
    }

    @Test
    public void wholeFrameFitsInBothOrientationsOnATallScreen() {
        PhotoFraming frame = PhotoFraming.choose(asList(PREVIEW), asList(JPEG), HD, 1920);
        float portrait = PhotoFraming.scale(1440, 3168, 960, 1280, true, frame);
        float landscape = PhotoFraming.scale(3168, 1440, 1280, 960, true, frame);
        assertEquals(1440, 960 * portrait, 0.01f);
        assertEquals(1920, 1280 * portrait, 0.01f);
        assertEquals(portrait, landscape, 0.0001f);
    }

    @Test
    public void fitsWideFallbackButKeepsTheTileFilled() {
        assertEquals(1920, 1280 * PhotoFraming.scale(1080, 2400, 720, 1280, true, null), 0.01f);
        assertEquals(2400, 1280 * PhotoFraming.scale(1080, 2400, 720, 1280, false, null), 0.01f);
        assertEquals(720, 1280 * PhotoFraming.scale(360, 720, 720, 1280, false, null), 0.01f);
    }

    @Test
    public void encoderFallbackKeepsFourThreeEvenWithALargerPreview() {
        PhotoFraming frame = PhotoFraming.choose(asList(new Size(1440, 1080)), asList(JPEG), HD, 1920);
        assertEquals(new Size(960, 720), frame.videoFallbackSize());
    }

    @Test
    public void usesTheFullHdWidthForTheFourThreePreviewWhenAvailable() {
        Size fullHd = new Size(1920, 1080);
        assertNull(PhotoFraming.choose(asList(PREVIEW), asList(JPEG), fullHd, 1920));
        PhotoFraming frame = PhotoFraming.choose(asList(PREVIEW, JPEG), asList(JPEG), fullHd, 1920);
        assertSame(JPEG, frame.preview);
        assertEquals(new Size(1440, 1080), frame.videoFallbackSize());
    }

    @Test
    public void fillsGalleryTileAndFitsExpandedCameraInASquareWindow() {
        PhotoFraming frame = PhotoFraming.choose(asList(PREVIEW), asList(JPEG), HD, 1920);
        float expanded = PhotoFraming.scale(720, 720, 960, 1280, true, frame);
        float tile = PhotoFraming.scale(720, 720, 960, 1280, false, frame);
        assertEquals(540, 960 * expanded, 0.01f);
        assertEquals(720, 1280 * expanded, 0.01f);
        assertEquals(1280, 1280 * tile, 0.01f);
    }
}
