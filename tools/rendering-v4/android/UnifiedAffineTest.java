package com.example.webedge;

import android.graphics.Matrix;
import android.view.View;
import android.widget.FrameLayout;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class UnifiedAffineTest {
    private final LiveAffineCoordinates coordinates = LiveAffineCoordinates.INSTANCE;

    @Test
    public void sameMatrixAndSampleBitsAcrossOrientationsAndEightPullDirections() {
        Matrix destination = new Matrix();
        Matrix source = new Matrix();
        Matrix scratch = new Matrix();
        Matrix before = new Matrix();
        Matrix after = new Matrix();
        for (float rotation : new float[]{0, 90, 180, 270}) {
            for (int direction = 0; direction < 8; direction++) {
                double angle = direction * Math.PI / 4;
                for (float progress : new float[]{0, .25f, .75f, 1, -.1068f}) {
                    float x = (float) Math.cos(angle) * progress * 36;
                    float y = (float) Math.sin(angle) * progress * 36;
                    destination.reset();
                    destination.preTranslate(31, -17);
                    destination.preRotate(rotation, 121, 96);
                    destination.preTranslate(x, y);
                    destination.preScale(.91f, 1.07f, 121, 96);
                    destination.preSkew(x / 260, y / 232, 121, 96);
                    source.setTranslate(-43, 9);
                    source.preScale(1.02f, .87f);
                    assertTrue(destination.invert(scratch));
                    before.setConcat(scratch, source);
                    assertTrue(coordinates.mapBetweenGlobals(source, destination, scratch, after));
                    assertMatrixBits(before, after);
                    float[] corners = {-21, -30, 0, 0, 260, 232, 130, 116, 290, 255};
                    float[] expected = corners.clone();
                    before.mapPoints(expected);
                    after.mapPoints(corners);
                    assertFloatBits(expected, corners);
                }
            }
        }
    }

    @Test
    public void singularTargetDoesNotPublishOutputAndNearSingularMatchesNative() {
        Matrix source = new Matrix();
        source.setTranslate(-4, 9);
        Matrix destination = new Matrix();
        Matrix scratch = new Matrix();
        Matrix output = new Matrix();
        output.setTranslate(51, -3);
        Matrix original = new Matrix(output);
        destination.setScale(0, 1);
        assertFalse(coordinates.mapBetweenGlobals(source, destination, scratch, output));
        assertMatrixBits(original, output);

        destination.setScale(1e-7f, 1f);
        assertTrue(destination.invert(scratch));
        original.setConcat(scratch, source);
        assertTrue(coordinates.mapBetweenGlobals(source, destination, scratch, output));
        assertMatrixBits(original, output);
    }

    @Test
    public void childEdgeConsumesExplicitPullOnlyOnceAndReadsLateChanges() {
        FrameLayout root = new FrameLayout(RuntimeEnvironment.getApplication());
        FrameLayout parent = new FrameLayout(root.getContext());
        View child = new View(root.getContext());
        root.addView(parent);
        parent.addView(child);
        root.layout(0, 0, 400, 400);
        parent.layout(12, 23, 340, 380);
        child.layout(30, 40, 150, 160);
        parent.scrollTo(5, 8);
        parent.setTranslationX(7);
        child.setPivotX(13);
        child.setPivotY(19);
        child.setRotation(32);
        child.setScaleX(.8f);
        child.setScaleY(1.11f);
        Matrix borrowed = new Matrix();
        borrowed.setTranslate(4, 9);
        coordinates.publish(child, borrowed);
        try {
            for (int offset : new int[]{4, -9}) {
                borrowed.setTranslate(offset, 3);
                Matrix expected = new Matrix();
                parent.transformMatrixToGlobal(expected);
                expected.preTranslate(child.getLeft() - parent.getScrollX(), child.getTop() - parent.getScrollY());
                expected.preConcat(borrowed);
                expected.preConcat(child.getMatrix());

                Matrix explicit = new Matrix();
                parent.transformMatrixToGlobal(explicit);
                coordinates.appendChild(explicit, child, parent, borrowed);
                assertMatrixBits(expected, explicit);

                Matrix registered = new Matrix();
                coordinates.toGlobal(child, registered);
                assertMatrixBits(expected, registered);
            }
        } finally {
            coordinates.publish(child, null);
        }
        Matrix platformOnly = new Matrix();
        child.transformMatrixToGlobal(platformOnly);
        Matrix resolved = new Matrix();
        coordinates.toGlobal(child, resolved);
        assertMatrixBits(platformOnly, resolved);
    }

    private static void assertMatrixBits(Matrix expected, Matrix actual) {
        float[] expectedValues = new float[9];
        float[] actualValues = new float[9];
        expected.getValues(expectedValues);
        actual.getValues(actualValues);
        assertFloatBits(expectedValues, actualValues);
    }

    private static void assertFloatBits(float[] expected, float[] actual) {
        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) {
            assertEquals("index " + i, Float.floatToRawIntBits(expected[i]), Float.floatToRawIntBits(actual[i]));
        }
    }
}
