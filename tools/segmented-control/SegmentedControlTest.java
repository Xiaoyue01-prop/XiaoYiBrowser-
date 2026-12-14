package com.example.webedge;

import android.app.Activity;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.activity.ComponentActivity;
import eightbitlab.com.blurview.BlurTarget;
import java.util.*;
import kotlin.Unit;
import kotlin.jvm.functions.Function1;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowChoreographer;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static java.time.Duration.ofMillis;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36, manifest=Config.NONE, qualifiers="w390dp-h840dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class SegmentedControlTest {
    Activity a;
    FrameLayout root, clip;
    GlassSystem.SegmentedControl control;
    ArrayList<Integer> commits = new ArrayList<>();
    long down;
    void advance(int frames) {
        for(int i=0;i<frames;i++) shadowOf(Looper.getMainLooper()).idleFor(ofMillis(16));
    }
    // Drain AndroidX springs before Robolectric replaces the Choreographer between tests.
    @After public void teardown() { clip.removeAllViews(); advance(65); }
    @Before public void setup() throws Exception {
        // Each test has a new frame scheduler. AndroidX caches the old one in a thread-local.
        var handler=Class.forName("androidx.dynamicanimation.animation.AnimationHandler").getDeclaredField("sAnimatorHandler");
        handler.setAccessible(true);
        ((ThreadLocal<?>)handler.get(null)).remove();
        ShadowChoreographer.setPaused(true);
        a=Robolectric.buildActivity(Activity.class).setup().get();
        org.robolectric.util.ReflectionHelpers.callStaticMethod(android.animation.ValueAnimator.class,
            "setDurationScale", org.robolectric.util.ReflectionHelpers.ClassParameter.from(float.class,1f));
        root=new FrameLayout(a);
        a.setContentView(root);
        clip=new FrameLayout(a);
        clip.setBackgroundColor(Color.BLACK);
        clip.setClipToOutline(true);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(308,48);
        lp.leftMargin=32; lp.topMargin=70;
        root.addView(clip,lp);
        control=new GlassSystem.SegmentedControl(a,1f,false,Arrays.asList("Cho phép","Hỏi lại","Chặn"),
            2,Color.BLUE,Color.RED,new ColorDrawable(Color.BLACK),null,28,12f,null,
            i->{commits.add(i);return Unit.INSTANCE;});
        clip.addView(control.getView());
        advance(35);
    }
    void touch(int action,float x) {
        long now=SystemClock.uptimeMillis();
        if(action==0) down=now;
        MotionEvent e=MotionEvent.obtain(down,now,action,x,24,0);
        assertTrue(control.getView().dispatchTouchEvent(e));
        e.recycle();
    }
    Object value(String key) throws Exception {
        View v=control.getView().getChildAt(control.getView().getChildCount()-1);
        var f=v.getClass().getDeclaredField(key);
        f.setAccessible(true);
        return f.get(v);
    }
    Bitmap render() {
        View decor=a.getWindow().getDecorView();
        Bitmap b=Bitmap.createBitmap(decor.getWidth(),decor.getHeight(),Bitmap.Config.ARGB_8888);
        decor.draw(new Canvas(b));
        return b;
    }
    @Test public void protrudesBeyondClippedAncestorsAndReturns() throws Exception {
        int[] origin=new int[2];
        clip.getLocationInWindow(origin);
        Bitmap before=render();
        touch(0,254); advance(35);
        Bitmap held=render();
        int x=origin[0]+254,y=origin[1]+24;
        for(int[] d:new int[][]{{0,-27},{0,27},{57,0}}) {
            int i=x+d[0],j=y+d[1];
            assertNotEquals(Arrays.toString(d),before.getPixel(i,j),held.getPixel(i,j));
        }
        touch(1,254); advance(50);
        assertNull(value("host"));
        assertTrue(before.sameAs(render()));
    }
    @Test public void followsAndReversesThenSettles() throws Exception {
        touch(0,254); advance(20);
        for(int i=1;i<=8;i++){touch(2,254-i*20); advance(1);}
        assertTrue((float)value("bend")<0);
        assertEquals(.4f,(float)value("position"),.001f);
        touch(2,106);
        assertTrue((float)value("bend")<0);
        for(int i=1;i<=9;i++){advance(1);touch(2,106+i*15);}
        assertTrue((float)value("bend")>0);
        assertTrue(commits.isEmpty());
        touch(1,152); advance(55);
        assertEquals(Arrays.asList(1),commits);
        assertEquals(1f,(float)value("position"),0f);
        assertEquals(0f,(float)value("bend"),0f);
        assertEquals(0f,(float)value("lift"),0f);
    }
    @Test public void tapTravelDeformsAndRetargetsWithoutRestart() throws Exception {
        touch(0,54); touch(1,54);
        advance(4);
        float before=(float)value("position");
        assertTrue(before>0f && before<2f);
        assertTrue((float)value("bend")<0f);
        Object spring=value("travel");
        touch(0,254); touch(1,254);
        assertSame(spring,value("travel"));
        assertEquals(before,(float)value("position"),.001f);
        advance(90);
        assertEquals(Arrays.asList(0,2),commits);
        assertEquals(2f,(float)value("position"),0f);
        assertEquals(0f,(float)value("bend"),0f);
        assertEquals(0f,(float)value("lift"),0f);
    }
    @Test public void compactWidthHonorsLabelsAndParentCap() {
        GlassSystem.SegmentedControl two=new GlassSystem.SegmentedControl(a,1f,false,
            Arrays.asList("A","B"),0,Color.BLUE,Color.RED,new ColorDrawable(Color.BLACK),null,28,12f,null,
            i->Unit.INSTANCE);
        assertEquals(154,two.preferredWidthPx(48));
        assertEquals(240,control.preferredWidthPx(48));
        int height=View.MeasureSpec.makeMeasureSpec(48,View.MeasureSpec.EXACTLY);
        two.getView().measure(View.MeasureSpec.makeMeasureSpec(308,View.MeasureSpec.AT_MOST),height);
        assertEquals(154,two.getView().getMeasuredWidth());
        two.getOptions().get(1).setText("Longer website permission label");
        assertTrue(two.preferredWidthPx(48)>154);
        two.getView().measure(View.MeasureSpec.makeMeasureSpec(200,View.MeasureSpec.AT_MOST),height);
        assertEquals(200,two.getView().getMeasuredWidth());
    }
    @Test public void cancelRegrabAndDetach() throws Exception {
        touch(0,54); advance(10); touch(3,54); advance(2);
        touch(0,154); advance(25);
        assertTrue(commits.isEmpty());
        assertEquals(2,control.getSelectedIndex());
        clip.removeAllViews();
        advance(40);
        assertNull(value("host"));
        assertEquals(0f,(float)value("lift"),0f);
    }
    @Test public void slowDragSplitsTextWithoutCommitting() throws Exception {
        touch(0,254); advance(25);
        for(int i=1;i<=20;i++) { touch(2,254-i*2); advance(2); }
        assertTrue((float)value("bend")<0f);
        assertTrue((float)value("bend")>-.3f);
        advance(30);
        assertEquals(0f,(float)value("bend"),0f);
        int[] p=new int[2];
        control.getOptions().get(1).getLocationInWindow(p);
        Bitmap pixels=render();
        int red=0,blue=0;
        for(int x=p[0]+22;x<p[0]+78;x++) for(int y=p[1]+8;y<p[1]+32;y++){
            int c=pixels.getPixel(x,y);
            if(Color.red(c)>Color.blue(c)+75) red++;
            if(Color.blue(c)>Color.red(c)+75) blue++;
        }
        assertTrue(red+" red "+blue+" blue",red>5 && blue>5);
        assertTrue(commits.isEmpty());
        touch(3,214);
    }
    @Test public void compoundIconHasTwoColorsWithinOneCell() {
        TextView label=control.getOptions().get(1);
        label.setText("");
        ColorDrawable icon=new ColorDrawable(Color.WHITE);
        icon.setBounds(0,0,70,16);
        label.setCompoundDrawables(null,icon,null,null);
        advance(10);
        touch(0,254); advance(25); touch(2,210); advance(20);
        Bitmap pixels=render();
        int[] p=new int[2];
        label.getLocationInWindow(p);
        int red=0,blue=0;
        for(int x=p[0];x<p[0]+100;x++) for(int y=p[1];y<p[1]+40;y++){
            int c=pixels.getPixel(x,y);
            if(c==Color.RED) red++;
            if(c==Color.BLUE) blue++;
        }
        assertTrue(red+" red "+blue+" blue",red>50 && blue>50);
        assertTrue(commits.isEmpty());
        touch(3,210);
    }
    @Test public void menuTabsRejectAndAcceptModeChange() throws Exception {
        ComponentActivity activity=Robolectric.buildActivity(ComponentActivity.class).create().get();
        FrameLayout host=new FrameLayout(activity);
        Unit u=Unit.INSTANCE;
        TabManager manager=new TabManager();
        TabSwitcherController tabs=new TabSwitcherController(activity,manager,Store.Companion.get(activity),
            host,()->false,Color.BLUE,()->u,t->u,t->u,()->u,s->s,()->u,()->u,b->false,e->u,l->u,null,s->u);
        var factory=tabs.getClass().getDeclaredMethod("createModePill",BlurTarget.class,Function1.class);
        factory.setAccessible(true);
        boolean[] accept={false};
        Function1<Boolean,Boolean> change=b->{
            if(accept[0])manager.switchMode(b);
            return accept[0];
        };
        FrameLayout pill=(FrameLayout)factory.invoke(tabs,new BlurTarget(activity),change);
        var field=tabs.getClass().getDeclaredField("modeControl");
        field.setAccessible(true);
        control=(GlassSystem.SegmentedControl)field.get(tabs);
        clip.removeAllViews();
        clip.addView(pill);
        advance(10);
        touch(0,235);touch(1,235);advance(45);
        assertFalse(manager.isPrivateMode());
        assertEquals(0,control.getSelectedIndex());
        assertEquals(0f,(float)value("position"),0f);
        accept[0]=true;
        touch(0,235);touch(1,235);
        control.getOptions().get(0).setText("23 tab");
        advance(45);
        assertTrue(manager.isPrivateMode());
        assertEquals(1,control.getSelectedIndex());
        assertEquals(1f,(float)value("position"),0f);
        assertEquals(0f,pill.getChildAt(0).getTranslationX(),0f);
    }
    @Test @Config(qualifiers="w840dp-h390dp-land-mdpi")
    public void landscapeDashboardKeepsFullWidthAtEdge() throws Exception {
        clip.getLayoutParams().width=776;
        control=new GlassSystem.SegmentedControl(a,1f,false,Arrays.asList("Bảo mật","Quyền website"),
            1,Color.BLUE,Color.RED,new ColorDrawable(Color.BLACK),null,28,12f,null,
            i->{commits.add(i);return Unit.INSTANCE;});
        clip.removeAllViews();
        clip.addView(control.getView());
        advance(20);
        touch(0,580); advance(30);
        RectF bounds=new RectF();
        ((Path)value("contour")).computeBounds(bounds,true);
        assertEquals(384f*1.2f,bounds.width(),.1f);
        assertEquals(48f*1.2f,bounds.height(),.1f);
        assertTrue(bounds.right+32<=840.1f);
        touch(1,580);
    }
}
