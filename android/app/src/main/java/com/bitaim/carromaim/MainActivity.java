package com.bitaim.carromaim;

import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.bitaim.carromaim.auto.AutoShootService;
import com.bitaim.carromaim.capture.MediaProjectionRequestActivity;
import com.bitaim.carromaim.capture.ScreenCaptureService;
import com.bitaim.carromaim.overlay.FloatingOverlayService;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_OVERLAY = 1001;
    // Local entry screen only; this is not server-side account security.
    private static final String APP_PASSWORD = "1999";
    private TextView tvStatus;
    private Button btnAutoPlay;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        View loginScreen = findViewById(R.id.login_screen);
        View mainContent = findViewById(R.id.main_content);
        EditText password = findViewById(R.id.et_password);
        TextView loginError = findViewById(R.id.tv_login_error);
        Button loginButton = findViewById(R.id.btn_login);

        loginButton.setOnClickListener(v -> {
            if (APP_PASSWORD.equals(password.getText().toString().trim())) {
                loginError.setVisibility(View.GONE);
                loginScreen.setVisibility(View.GONE);
                mainContent.setVisibility(View.VISIBLE);
                initialiseControls();
            } else {
                loginError.setText("كلمة المرور غير صحيحة، حاول مرة ثانية");
                loginError.setVisibility(View.VISIBLE);
                password.setText("");
            }
        });
    }

    private void initialiseControls() {
        tvStatus = findViewById(R.id.tv_status);
        Button btnOverlay = findViewById(R.id.btn_overlay);
        btnOverlay.setOnClickListener(v -> toggleOverlay());

        Button btnCapture = findViewById(R.id.btn_capture);
        btnCapture.setOnClickListener(v -> requestCapture());

        Button btnAccessibility = findViewById(R.id.btn_accessibility);
        btnAccessibility.setOnClickListener(v -> openAccessibilitySettings());

        btnAutoPlay = findViewById(R.id.btn_autoplay);
        btnAutoPlay.setOnClickListener(v -> toggleAutoPlay());

        updateStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (tvStatus != null) updateStatus();
    }

    private void toggleOverlay() {
        if (!hasOverlayPermission()) {
            requestOverlayPermission();
            return;
        }
        if (FloatingOverlayService.INSTANCE != null) {
            Intent i = new Intent(this, FloatingOverlayService.class);
            i.setAction("ACTION_STOP");
            startService(i);
            stopService(new Intent(this, ScreenCaptureService.class));
            tvStatus.setText("تم إيقاف نافذة المساعدة.");
        } else {
            Intent i = new Intent(this, FloatingOverlayService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i);
            else startService(i);
            tvStatus.setText("تم تشغيل النافذة — اضغط الأيقونة العائمة.");
        }
        updateStatus();
    }

    private void requestCapture() {
        if (!hasOverlayPermission()) { requestOverlayPermission(); return; }
        Intent i = new Intent(this, MediaProjectionRequestActivity.class);
        startActivity(i);
    }

    private void toggleAutoPlay() {
        FloatingOverlayService overlay = FloatingOverlayService.INSTANCE;
        if (overlay == null) {
            Toast.makeText(this, "شغّل نافذة المساعدة أولاً.", Toast.LENGTH_LONG).show();
            return;
        }
        if (ScreenCaptureService.INSTANCE == null) {
            Toast.makeText(this, "شغّل تحليل الشاشة وامنح الإذن أولاً.", Toast.LENGTH_LONG).show();
            return;
        }
        if (!AutoShootService.isReady()) {
            Toast.makeText(this, "فعّل خدمة القيادة من إعدادات إمكانية الوصول أولاً.", Toast.LENGTH_LONG).show();
            openAccessibilitySettings();
            return;
        }
        boolean enable = !overlay.isAutoPlayEnabled();
        overlay.setAutoPlay(enable);
        Toast.makeText(this, enable ? "تم تشغيل اللعب التلقائي." : "تم إيقاف اللعب التلقائي.",
                Toast.LENGTH_SHORT).show();
        updateStatus();
    }

    private void openAccessibilitySettings() {
        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private boolean hasOverlayPermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || Settings.canDrawOverlays(this);
    }

    private void requestOverlayPermission() {
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        startActivityForResult(i, REQ_OVERLAY);
    }

    private void updateStatus() {
        boolean overlay = FloatingOverlayService.INSTANCE != null;
        boolean capture = ScreenCaptureService.INSTANCE != null;
        boolean accessibility = AutoShootService.isReady();
        boolean autoplay = overlay && FloatingOverlayService.INSTANCE.isAutoPlayEnabled();

        tvStatus.setText("النافذة: " + (overlay ? "تعمل" : "متوقفة")
                + "  |  تحليل الشاشة: " + (capture ? "يعمل" : "متوقف")
                + "  |  إمكانية التسديد: " + (accessibility ? "جاهزة" : "غير مفعّلة")
                + "  |  اللعب التلقائي: " + (autoplay ? "يعمل" : "متوقف"));

        if (btnAutoPlay != null) {
            btnAutoPlay.setText(autoplay ? "إيقاف اللعب التلقائي" : "تشغيل اللعب التلقائي");
        }
    }
}
