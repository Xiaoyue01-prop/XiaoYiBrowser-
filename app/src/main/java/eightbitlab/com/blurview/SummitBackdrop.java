package eightbitlab.com.blurview;

import android.graphics.RenderNode;

/** Adapter for the GPU display list owned by the pinned BlurView 3.2.0 BlurTarget. */
public final class SummitBackdrop {
    private SummitBackdrop() {}

    public static RenderNode displayList(BlurTarget target) {
        return target.renderNode;
    }
}
