package com.example.webedge.passkeylab;

import android.app.Activity;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.util.Base64;
import android.view.View;
import android.widget.*;
import androidx.credentials.*;
import androidx.credentials.exceptions.*;
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException;
import androidx.credentials.exceptions.publickeycredential.GetPublicKeyCredentialDomException;
import org.json.*;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

public final class Lab extends Activity {
    static final String RP = "summit-passkey.cestmalune.workers.dev";
    static final int FLAGS = Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING;
    static final SecureRandom RNG = new SecureRandom();
    final CancellationSignal stop = new CancellationSignal();
    final List<Button> actions = new ArrayList<>();
    LinearLayout body;
    TextView status;
    EditText token;
    CredentialManager manager;
    static byte[] random(int size) {
        byte[] data = new byte[size];
        RNG.nextBytes(data);
        return data;
    }
    static String encode(byte[] data) { return Base64.encodeToString(data, FLAGS); }
    static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        manager = CredentialManager.create(this);
        ScrollView scroll = new ScrollView(this);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(22 * getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad*3, pad, pad*3);
        scroll.addView(body);
        setContentView(scroll);
        label("Summit Passkey Lab 1.2", 26);
        label("Chỉ dùng dữ liệu mẫu. Chọn Google Password Manager và cùng một Passkey trên hai máy.", 16);
        button("1 · Máy A — Tạo Passkey thử", v -> createPasskey(true));
        button("2 · Máy A — Mã hóa mẫu", v -> evaluate(true));
        label("Sao chép mã mẫu sang máy B. Có thể thử mở ngay trên A trước.", 16);
        token = new EditText(this);
        token.setHint("Mã mẫu");
        token.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        token.setId(100);
        body.addView(token);
        button("Sao chép mã mẫu", v -> {
            String s = token.getText().toString().trim();
            if (!valid(s)) { finishStep("Cần mã mẫu hợp lệ."); return; }
            getSystemService(android.content.ClipboardManager.class).setPrimaryClip(
                android.content.ClipData.newPlainText("Summit Lab",s));
            finishStep("Đã sao chép mã mẫu.");
        });
        button("3 · Mở mã mẫu trên A hoặc B", v -> evaluate(false));
        status = label("Máy B chỉ cần dán mã và thực hiện bước 3.", 17);
        label(RP, 13);
        label("Chỉ khi bước 1 lỗi. Phép thử này có thể tạo thêm một Passkey riêng, không dùng cho bước 2.", 14);
        button("Thử đăng ký không yêu cầu PRF", v -> createPasskey(false));
    }
    TextView label(String text, int size) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setPadding(0,16,0,16);
        body.addView(t);
        return t;
    }
    void button(String title, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(title);
        b.setOnClickListener(listener);
        actions.add(b);
        body.addView(b);
    }
    void busy() {
        for (Button b : actions) b.setEnabled(false);
        token.setEnabled(false);
        status.setText("Chờ xác nhận trên Android…");
    }
    void finishStep(String message) {
        if (isDestroyed()) return;
        status.setText(message);
        for (Button b : actions) b.setEnabled(true);
        token.setEnabled(true);
    }
    @Override public void onDestroy() {
        stop.cancel();
        super.onDestroy();
    }
    private static String describeError(Exception error) {
        String type = error.getClass().getSimpleName();
        CharSequence detail = null;
        if (error instanceof CreatePublicKeyCredentialDomException) {
            CreatePublicKeyCredentialDomException e = (CreatePublicKeyCredentialDomException) error;
            type = e.getDomError().getClass().getSimpleName();
            detail = e.getErrorMessage();
        } else if (error instanceof GetPublicKeyCredentialDomException) {
            GetPublicKeyCredentialDomException e = (GetPublicKeyCredentialDomException) error;
            type = e.getDomError().getClass().getSimpleName();
            detail = e.getErrorMessage();
        }
        return type + " · " + hints(detail == null ? error.getMessage() : detail.toString());
    }

    // Only display fixed labels and provider status codes. Never echo provider input.
    static String hints(String message) {
        if (message == null || message.trim().isEmpty()) return "NO_DETAIL";
        String m = message.toLowerCase(Locale.ROOT);
        List<String> tags = new ArrayList<>();
        java.util.regex.Matcher code = java.util.regex.Pattern.compile("\\b50[0-9]{3}\\b").matcher(m);
        if (code.find()) tags.add(code.group());
        if (m.matches("(?s).*(asset[ _-]?links?|\\bdal\\b|affiliation).*")) tags.add("DAL");
        if (m.matches("(?s).*(relying party|rp[ _-]?id|domain).*")) tags.add("RP");
        if (m.contains("origin")) tags.add("ORIGIN");
        if (m.contains("certificat") || m.contains("signature")) tags.add("CERT");
        if (m.contains("package") || m.contains("calling app")) tags.add("APP");
        if (m.contains("validat") || m.contains("verif")) tags.add("VERIFY");
        if (m.contains("network") || m.contains("timeout")) tags.add("NETWORK");
        if (m.contains("prf")) tags.add("PRF");
        if (m.contains("unsupported") || m.contains("not supported")) tags.add("UNSUPPORTED");
        return tags.isEmpty() ? "OTHER" : String.join("/", tags);
    }

    void createPasskey(boolean withPrf) {
        busy();
        try {
            String name = (withPrf ? "Summit Lab " : "Control ") + encode(random(4));
            JSONObject request = new JSONObject()
                .put("rp", new JSONObject().put("id",RP).put("name","Summit Passkey Lab"))
                .put("user",new JSONObject().put("id",encode(random(32))).put("name",name).put("displayName",name))
                .put("challenge",encode(random(32)))
                .put("pubKeyCredParams",new JSONArray().put(new JSONObject().put("type","public-key").put("alg",-7)))
                .put("authenticatorSelection",new JSONObject().put("residentKey","required").put("userVerification","required"));
            if (withPrf) request.put("extensions",new JSONObject().put("prf",new JSONObject()));
            manager.createCredentialAsync(this,new CreatePublicKeyCredentialRequest(request.toString()),
                stop,getMainExecutor(),new CredentialManagerCallback<CreateCredentialResponse,CreateCredentialException>() {
                    public void onResult(CreateCredentialResponse response) {
                        finishStep(withPrf ? "Đã tạo " + name + ". Chọn đúng tên này ở bước 2 và 3."
                            : "Control OK · Đã tạo " + name + ". Dừng tại đây.");
                    }
                    public void onError(CreateCredentialException e) {
                        finishStep((withPrf ? "Bước 1" : "Control") + " · " + describeError(e));
                    }
                });
        } catch (Exception e) { finishStep("Lỗi tạo yêu cầu · " + e.getClass().getSimpleName()); }
    }
    static boolean valid(String text) { return text.matches("S1-[A-Za-z0-9_-]{52}"); }
    void evaluate(boolean encrypt) {
        String input = token.getText().toString().trim();
        if (!encrypt && !valid(input)) { finishStep("Kiểm tra mã mẫu đã dán."); return; }
        busy();
        try {
            JSONObject eval = new JSONObject().put("first",encode(utf8("Summit Passkey Lab sample only v1")));
            JSONObject request = new JSONObject().put("rpId",RP).put("challenge",encode(random(32)))
                .put("userVerification","required")
                .put("extensions",new JSONObject().put("prf",new JSONObject().put("eval",eval)));
            GetCredentialRequest get = new GetCredentialRequest(Collections.singletonList(
                new GetPublicKeyCredentialOption(request.toString())));
            manager.getCredentialAsync(this,get,stop,getMainExecutor(),
                new CredentialManagerCallback<GetCredentialResponse,GetCredentialException>() {
                    public void onResult(GetCredentialResponse response) {
                        if (isDestroyed()) return;
                        byte[] secret = null;
                        try {
                            PublicKeyCredential pk = (PublicKeyCredential)response.getCredential();
                            JSONObject obj = new JSONObject(pk.getAuthenticationResponseJson());
                            String field = obj.getJSONObject("clientExtensionResults").getJSONObject("prf")
                                .getJSONObject("results").getString("first");
                            secret = Base64.decode(field,FLAGS);
                            if (secret.length != 32) { finishStep("Độ dài PRF không hợp lệ."); return; }
                            if (encrypt) {
                                token.setText(Sample.seal(secret));
                                finishStep("Đã nhận PRF và mã hóa mẫu. Thử bước 3.");
                            } else {
                                finishStep(Sample.opens(secret,input) ? "ĐẠT · Đã giải mã đúng mẫu." : "Sai nội dung mẫu.");
                            }
                        } catch (JSONException e) { finishStep("Thiếu kết quả PRF từ nhà cung cấp."); }
                        catch (AEADBadTagException e) { finishStep("Kiểm tra lại Passkey và mã đã dán."); }
                        catch (Exception e) { finishStep("Lỗi · " + e.getClass().getSimpleName()); }
                        finally { if (secret != null) Arrays.fill(secret,(byte)0); }
                    }
                    public void onError(GetCredentialException e) {
                        finishStep((encrypt ? "Bước 2" : "Bước 3") + " · Lấy Passkey thất bại · " + describeError(e));
                    }
                });
        } catch (Exception e) { finishStep("Lỗi tạo yêu cầu · " + e.getClass().getSimpleName()); }
    }
}
