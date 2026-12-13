package com.example.webedge;

import android.app.Activity;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static java.time.Duration.ofMillis;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36, manifest=Config.NONE)
public class ElasticTouchTest {
    ElasticScrollView scroll;
    View body;
    long start;
    int w,h;

    void layout(int width, int height, int length) {
        w=width; h=height;
        Activity a=Robolectric.buildActivity(Activity.class).setup().get();
        scroll=new ElasticScrollView(a);
        body=new View(a);
        org.robolectric.shadows.ShadowChoreographer.setPaused(true);
        body.setMinimumHeight(length);
        org.robolectric.util.ReflectionHelpers.callStaticMethod(android.animation.ValueAnimator.class, "setDurationScale", org.robolectric.util.ReflectionHelpers.ClassParameter.from(float.class,1f));
        body.setClickable(true);
        scroll.addView(body,new FrameLayout.LayoutParams(-1,length));
        a.setContentView(scroll,new FrameLayout.LayoutParams(w,h));
        scroll.measure(View.MeasureSpec.makeMeasureSpec(w,1073741824),View.MeasureSpec.makeMeasureSpec(h,1073741824));
        scroll.layout(0,0,w,h);
        shadowOf(Looper.getMainLooper()).idleFor(ofMillis(100)); assertEquals(length, body.getHeight()); assertEquals(height, scroll.getHeight());
    }
    void event(int action,float x,float y) {
        long now=SystemClock.uptimeMillis();
        if(action==0) start=now;
        MotionEvent e=MotionEvent.obtain(start,now,action,x,y,0);
        scroll.dispatchTouchEvent(e);
        e.recycle();
        shadowOf(Looper.getMainLooper()).idleFor(ofMillis(12));
    }
    @Test public void edgesAndReverse() {
        layout(300,600,1200);
        event(0,90,100); event(2,90,145); event(2,90,245);
        assertTrue(body.getTranslationY()>0);
        assertEquals(0,scroll.getScrollY());
        event(2,90,110);
        assertTrue(scroll.getScrollY()>0);
        assertEquals(0f,body.getTranslationY(),0f);
        event(3,90,110);
        scroll.scrollTo(0,600);
        event(0,90,440); event(2,90,390); event(2,90,270);
        assertTrue(body.getTranslationY()<0);
        event(1,90,270);
        shadowOf(Looper.getMainLooper()).idleFor(ofMillis(1200));
        assertEquals(0f,body.getTranslationY(),0.1f);
    }
    @Test public void catchSpringLandscape() {
        layout(600,260,900);
        event(0,100,20); event(2,100,80); event(2,100,190); event(1,100,190);
        shadowOf(Looper.getMainLooper()).idleFor(ofMillis(64)); float before=body.getTranslationY();
        assertTrue(before>0);
        event(0,100,90); event(2,100,160);
        assertTrue(body.getTranslationY()>before);
        event(3,100,160);
        shadowOf(Looper.getMainLooper()).idleFor(ofMillis(1500));
        assertEquals(0f,body.getTranslationY(),0.1f);
    }
    @Test public void noRange() {
        layout(300,600,480);
        event(0,90,100); event(2,90,145); event(2,90,245);
        assertEquals(0f,body.getTranslationY(),0f);
        assertFalse(scroll.canScrollVertically(1));
        event(1,90,245);
    }
    @Test public void swipeKeepsOwnership() {
        layout(300,600,1200);
        event(0,40,300); event(2,160,230); event(2,160,110); event(1,160,110);
        assertEquals(0,scroll.getScrollY());
        assertEquals(0f,body.getTranslationY(),0f);
    }
    @Test public void holdThenDrag() {
        layout(300,600,1200);
        boolean[] held={false};
        body.setOnLongClickListener(v->{ held[0]=true; v.getParent().requestDisallowInterceptTouchEvent(true); return true; });
        event(0,40,300); shadowOf(Looper.getMainLooper()).idleFor(ofMillis(1100));
        event(2,40,200); event(2,40,110); event(1,40,110);
        assertTrue(held[0]); assertEquals(0,scroll.getScrollY());
    }
    @Test public void interruptNativeFling() {
        layout(300,600,4000);
        scroll.fling(3000);
        for(int i=0;i<5;i++){ shadowOf(Looper.getMainLooper()).idleFor(ofMillis(16)); scroll.computeScroll(); }
        assertTrue(scroll.getScrollY()>0);
        event(0,100,200);
        int at=scroll.getScrollY();
        shadowOf(Looper.getMainLooper()).idleFor(ofMillis(60)); scroll.computeScroll();
        assertEquals(at,scroll.getScrollY());
        event(2,100,270); event(2,100,330);
        assertTrue(scroll.getScrollY()<at);
        event(3,100,330);
    }
    @Test public void nativeImpact() {
        layout(300,600,1200);
        scroll.fling(5200);
        boolean bounced=false;
        for(int i=0;i<60;i++) {
            shadowOf(Looper.getMainLooper()).idleFor(ofMillis(16));
            scroll.computeScroll();
            bounced |= body.getTranslationY()<0f;
        }
        assertTrue(bounced);
        assertEquals(600,scroll.getScrollY());
        assertEquals(0f,body.getTranslationY(),0.1f);
    }
    @Test public void eightDirectionsWithElasticPull() {
        for (int length : new int[]{480,1200}) {
            layout(300,600,length);
            boolean[] claimed={false};
            ElasticPull.INSTANCE.menu(body);
            ElasticPull.INSTANCE.bind(body,body,false,
                () -> { claimed[0]=true; return true; }, (v,e) -> kotlin.Unit.INSTANCE);
            for(int dx=-1;dx<=1;dx++) for(int dy=-1;dy<=1;dy++) {
                if(dx==0 && dy==0) continue;
                claimed[0]=false;
                scroll.scrollTo(0,length>600?300:0);
                event(0,150,230);
                event(2,150+dx*45,230+dy*45);
                event(2,150+dx*80,230+dy*80);
                assertEquals(length<600 || dy==0,claimed[0]);
                if(length>600 && dy!=0) assertTrue(scroll.getScrollY()!=300);
                event(3,150,230);
                shadowOf(Looper.getMainLooper()).idleFor(ofMillis(700));
            }
        }
    }
}
