package eightbitlab.com.blurview;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RenderNode;

/** Adapter for the GPU display list owned by the pinned BlurView 3.2.0 BlurTarget. */
public final class SummitBackdrop {
    private SummitBackdrop() {}

    public static RenderNode displayList(BlurTarget target) {
        return target.renderNode;
    }
    public static void drawNoise(Canvas canvas, Context context, int width, int height) {
        Noise.apply(canvas, context, width, height);
    }
}
