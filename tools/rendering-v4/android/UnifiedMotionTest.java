package com.example.webedge;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36)
public class UnifiedMotionTest {
    private final AnimationSystem motion = AnimationSystem.INSTANCE;

    @Test
    public void nativeValueAndSpecMatchAtSixtyNinetyAndOneTwentyHertzSampleTimes() {
        for (float[] endpoints : new float[][]{{.1f, 1f}, {1f, .2f}}) {
            float from = endpoints[0];
            float to = endpoints[1];
            assertTrajectory(oldTimeline(from, to, 93, new LinearInterpolator()),
                    motion.floatTimeline(from, to, 93, new LinearInterpolator()));
            assertTrajectory(oldTimeline(from, to, 600, new PathInterpolator(.35f, 0f, .65f, 1f)),
                    motion.glassToneAnimator(from, to));
        }
    }

    @Test
    public void sheetForwardAndReverseKeepTheOriginalCurveAndDuration() {
        for (float from : new float[]{0, 1}) {
            assertTrajectory(oldTimeline(from, 1 - from, 300, new PathInterpolator(.22f, .82f, .25f, 1f)),
                    motion.floatTimeline(from, 1 - from, 300, new PathInterpolator(.22f, .82f, .25f, 1f)));
        }
    }

    @Test
    public void defaultCancelUsesPlatformCallbackOrderAndDisposalIsSilent() {
        ValueAnimator old = oldTimeline(0, 1, 90, new LinearInterpolator());
        ValueAnimator candidate = motion.floatTimeline(0, 1, 90, new LinearInterpolator());
        List<String> before = observe(old);
        List<String> after = observe(candidate);
        old.start();
        old.cancel();
        candidate.start();
        candidate.cancel();
        assertEquals(List.of("start", "cancel", "end"), before);
        assertEquals(before, after);

        List<String> discarded = observe(candidate);
        candidate.start();
        discarded.clear();
        motion.discardTimeline(candidate);
        assertEquals(List.of(), discarded);
        assertFalse(candidate.isStarted());

        ValueAnimator replacement = motion.floatTimeline(.3f, 1, 90, new LinearInterpolator());
        List<String> current = observe(replacement);
        replacement.start();
        replacement.end();
        assertEquals(List.of("start", "end"), current);
        assertEquals(1f, ((Number) replacement.getAnimatedValue()).floatValue(), 0f);
    }

    private static ValueAnimator oldTimeline(float from, float to, long duration, TimeInterpolator curve) {
        ValueAnimator animator = ValueAnimator.ofFloat(from, to);
        animator.setDuration(duration);
        animator.setInterpolator(curve);
        return animator;
    }

    private static void assertTrajectory(ValueAnimator before, ValueAnimator after) {
        assertFalse(after.isStarted());
        assertEquals(before.getDuration(), after.getDuration());
        assertEquals(before.getStartDelay(), after.getStartDelay());
        assertEquals(before.getRepeatCount(), after.getRepeatCount());
        assertEquals(before.getRepeatMode(), after.getRepeatMode());
        for (int rate : new int[]{60, 90, 120}) {
            for (int frame = 0; frame <= rate * before.getDuration() / 1000 + 1; frame++) {
                long t = Math.min(before.getDuration(), Math.round(frame * 1000.0 / rate));
                before.setCurrentPlayTime(t);
                after.setCurrentPlayTime(t);
                assertEquals("time " + t,
                        Float.floatToRawIntBits(((Number) before.getAnimatedValue()).floatValue()),
                        Float.floatToRawIntBits(((Number) after.getAnimatedValue()).floatValue()));
            }
        }
    }

    private static List<String> observe(ValueAnimator animator) {
        List<String> calls = new ArrayList<>();
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationStart(Animator animation) { calls.add("start"); }
            @Override public void onAnimationCancel(Animator animation) { calls.add("cancel"); }
            @Override public void onAnimationEnd(Animator animation) { calls.add("end"); }
        });
        return calls;
    }
}
