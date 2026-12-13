package com.example.webedge;

import android.app.Activity;
import android.Manifest;
import android.net.Uri;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import androidx.activity.ComponentActivity;
import eightbitlab.com.blurview.BlurTarget;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.Implementation;
import org.robolectric.shadow.api.Shadow;
import android.app.Dialog;
import android.os.Looper;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.lang.reflect.Field;
import javax.crypto.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static java.time.Duration.ofMillis;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36, shadows=PrivacyDashboardTest.GeoCache.class, manifest=Config.NONE, qualifiers="w390dp-h840dp-mdpi")
public class PrivacyDashboardTest {
    private SitePermissionVault vault;
    private View root;
    private final String site="https://current.example.org:8443";
    private void idle() { for(int i=0;i<75;i++) shadowOf(Looper.getMainLooper()).idleFor(ofMillis(16)); }

    private void open(boolean incognito) throws Exception {
        ShadowChoreographer.setPaused(true);
        Activity a=Robolectric.buildActivity(Activity.class).setup().get();
        org.robolectric.util.ReflectionHelpers.callStaticMethod(android.animation.ValueAnimator.class, "setDurationScale", org.robolectric.util.ReflectionHelpers.ClassParameter.from(float.class,1f));
        Store store=testStore(a);
        fillList();
        BrowserToolsController tools=new BrowserToolsController(a,store,()->null,Collections::emptyList,
            ()->site+"/path",()->null,()->null,()->incognito,1f,()->false,0xff111111,0xff0055cc,
            msg->{System.out.println(msg);return kotlin.Unit.INSTANCE;});
        tools.showPrivacy();
        idle();
        Dialog d=ShadowDialog.getLatestDialog();
        root=d.getWindow().getDecorView();
        assertNotNull(find("Bảo mật"));
        assertNull(find("API-Football"));
        assertNull(find("Gemini"));
        tap(find("Quyền website"));
        assertNotNull(find(site));
    }

    private Store testStore(Activity a) throws Exception {
        Store store=Store.Companion.get(a);
        KeyGenerator kg=KeyGenerator.getInstance("AES");
        kg.init(256);
        SecretKey key=kg.generateKey();
        vault=new SitePermissionVault(a.getSharedPreferences("probe",0),create->key);
        Field field=Store.class.getDeclaredField("sitePermissions");
        field.setAccessible(true);
        field.set(store,vault);
        return store;
    }
    private void fillList() {
        for(int i=0;i<18;i++) assertTrue(vault.update("https://s"+i+".example.org",SiteCapability.CAMERA,PermissionState.ALLOW));
    }

    private List<TextView> matching(String value) {
        List<TextView> out=new ArrayList<>();
        walk(root,value,out);
        return out;
    }
    private void walk(View v,String value,List<TextView> out) {
        if (v instanceof TextView && ((TextView)v).getText().toString().equals(value)) out.add((TextView)v);
        if (v instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++) walk(g.getChildAt(i),value,out);
        }
    }
    private TextView find(String value) {
        List<TextView> matches=matching(value);
        return matches.isEmpty()?null:matches.get(0);
    }
    private void tap(View v) {
        assertNotNull(v);
        int[] p=new int[2]; v.getLocationInWindow(p);
        int[] windowOffset=new int[2];
        root.getLocationInWindow(windowOffset);
        p[0]-=windowOffset[0]; p[1]-=windowOffset[1];
        long now=SystemClock.uptimeMillis();
        for (int action=0;action<=1;action++) {
            MotionEvent e=MotionEvent.obtain(now,now+action*24,action,p[0]+v.getWidth()/2f,p[1]+v.getHeight()/2f,0);
            root.dispatchTouchEvent(e);
            e.recycle();
        }
        idle();
    }
    @Test public void dashboardAndSubmenu() throws Exception {
        open(false);
        for(int i=0;i<18;i++) assertNotNull(find("https://s"+i+".example.org"));
        assertNotNull(find("Đặt lại tất cả quyền đã lưu"));
        tap(find(site));
        for(String s: new String[]{"Máy ảnh","Microphone","Vị trí"}) assertNotNull(s,find(s));
        for(String s: new String[]{"Cho phép","Hỏi lại","Chặn"}) assertEquals(s,3,matching(s).size());
        tap(find("Cho phép"));
        assertEquals(PermissionState.ALLOW,vault.lookup(site,false).getCamera());
        assertEquals(PermissionState.ASK,vault.lookup(site,false).getMicrophone());
        tap(find("Hỏi lại"));
        assertFalse(vault.entries().containsKey(site));
    }
    @Test public void privateDashboard() throws Exception {
        open(true);
        assertNull(find("https://s1.example.org"));
        assertNull(find("Đặt lại tất cả quyền đã lưu"));
        tap(find(site));
        assertNull(find("Cho phép"));
    }

    @Implements(GeolocationPermissions.class)
    public static class GeoCache {
        static final Set<String> cleared=new HashSet<>();
        @Implementation protected static GeolocationPermissions getInstance() {
            return Shadow.newInstanceOf(GeolocationPermissions.class);
        }
        @Implementation protected void clear(String origin) { cleared.add(origin); }
        @Implementation protected void clearAll() { cleared.add("*"); }
    }

    @Test public void revokeLocationAndReset() throws Exception {
        open(false);
        GeoCache.cleared.clear();
        tap(find(site));
        tap(matching("Chặn").get(2));
        assertTrue(GeoCache.cleared.contains(site));
        assertEquals(PermissionState.DENY,vault.lookup(site,false).getLocation());
        long now=SystemClock.uptimeMillis();
        for(int action=0;action<=1;action++) {
            MotionEvent event=MotionEvent.obtain(now,now+action*24,action,4,6,0);
            root.dispatchTouchEvent(event);
            event.recycle();
        }
        idle();
        assertTrue(find("Đặt lại tất cả quyền đã lưu").performClick());
        idle();
        tap(find("Đặt lại"));
        assertTrue(GeoCache.cleared.contains("*"));
        assertTrue(vault.entries().isEmpty());
    }

    private class Request extends PermissionRequest {
        String[] requested;
        String[] granted;
        boolean denied;
        Request(String... requested) { this.requested=requested; }
        public Uri getOrigin() { return Uri.parse(site); }
        public String[] getResources() { return requested; }
        public void grant(String[] subset) { granted=subset; }
        public void deny() { denied=true; }
    }

    private WebPermissionController controller(boolean runtime) throws Exception {
        ShadowChoreographer.setPaused(true);
        var host=Robolectric.buildActivity(ComponentActivity.class).create(); ComponentActivity a=host.get();
        Store store=testStore(a);
        FrameLayout frame=new FrameLayout(a);
        BlurTarget blur=new BlurTarget(a);
        frame.addView(blur);
        a.setContentView(frame);
        root=frame;
        GlassDialogController dialog=new GlassDialogController(a,frame,blur,1f,()->false,0xff111111,
            0xff0066cc,()->null,secure->kotlin.Unit.INSTANCE);
        if(runtime) shadowOf(a.getApplication()).grantPermissions(Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,Manifest.permission.ACCESS_COARSE_LOCATION);
        WebPermissionController c=new WebPermissionController(a,store,()->dialog,()->false,()->false); host.start().resume().visible(); idle(); return c;
    }

    @Test public void mixedCaptureAndRuntime() throws Exception {
        WebPermissionController c=controller(true);
        vault.update(site,SiteCapability.CAMERA,PermissionState.DENY);
        vault.update(site,SiteCapability.MICROPHONE,PermissionState.ALLOW);
        Request r=new Request(PermissionRequest.RESOURCE_AUDIO_CAPTURE,PermissionRequest.RESOURCE_VIDEO_CAPTURE,
            PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID);
        c.requestMedia(r,false);
        assertArrayEquals(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE},r.granted);
        Request unsupported=new Request(PermissionRequest.RESOURCE_MIDI_SYSEX);
        c.requestMedia(unsupported,false);
        assertTrue(unsupported.denied);
        vault.update(site,SiteCapability.LOCATION,PermissionState.ALLOW);
        boolean[] result={false,true};
        c.requestGeolocation(site,(origin,allowed,retain)->{ result[0]=allowed; result[1]=retain; },false,this);
        assertTrue(result[0]);
        assertFalse(result[1]);
    }

    @Test public void revokedBeforeRuntimeResult() throws Exception {
        WebPermissionController c=controller(false);
        vault.update(site,SiteCapability.CAMERA,PermissionState.ALLOW);
        Request r=new Request(PermissionRequest.RESOURCE_VIDEO_CAPTURE);
        c.requestMedia(r,false);
        assertNull(r.granted);
        assertFalse(r.denied);
        vault.reset();
        shadowOf(org.robolectric.RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA);
        java.lang.reflect.Method m=c.getClass().getDeclaredMethod("onMediaRuntimeResult");
        m.setAccessible(true);
        m.invoke(c);
        assertNull(r.granted);
        assertTrue(r.denied);
    }

    @Test public void privateMediaPromptNeverPersists() throws Exception {
        WebPermissionController c=controller(true);
        vault.update(site,SiteCapability.CAMERA,PermissionState.DENY);
        Request r=new Request(PermissionRequest.RESOURCE_VIDEO_CAPTURE);
        c.requestMedia(r,true);
        idle();
        assertTrue(find("Cho phép lần này").performClick());
        idle();
        assertArrayEquals(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE},r.granted);
        assertEquals(PermissionState.DENY,vault.lookup(site,false).getCamera());
    }

    @Test public void separatePromptsAndOneTimeChoice() throws Exception {
        WebPermissionController c=controller(true);
        Request r=new Request(PermissionRequest.RESOURCE_AUDIO_CAPTURE, PermissionRequest.RESOURCE_VIDEO_CAPTURE);
        c.requestMedia(r,false);
        idle();
        assertNotNull(find("Máy ảnh"));
        tap(find("Chỉ lần này"));
        assertNotNull(find("Microphone"));
        tap(find("Từ chối"));
        assertArrayEquals(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE},r.granted);
        assertEquals(PermissionState.ASK,vault.lookup(site,false).getCamera());
        assertEquals(PermissionState.DENY,vault.lookup(site,false).getMicrophone());
    }

    @Test @Config(qualifiers="w840dp-h390dp-land-mdpi")
    public void compactLandscape() throws Exception {
        open(false);
        View label=find(site);
        View list=label;
        while (!(list instanceof ElasticScrollView)) list=(View)list.getParent();
        list.scrollTo(0,100);
        idle();
        tap(label);
        assertEquals(3,matching("Chặn").size());
        View parent=matching("Chặn").get(2);
        while (!(parent instanceof ElasticScrollView)) parent=(View)parent.getParent();
        assertTrue(parent.canScrollVertically(1));
    }
}
