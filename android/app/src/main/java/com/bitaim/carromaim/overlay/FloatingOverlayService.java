package com.bitaim.carromaim.overlay;

import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.PixelFormat;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.bitaim.carromaim.MainActivity;
import com.bitaim.carromaim.R;
import com.bitaim.carromaim.auto.AutoShootService;
import com.bitaim.carromaim.capture.ScreenCaptureService;
import com.bitaim.carromaim.cv.CarromAI;
import com.bitaim.carromaim.cv.Coin;
import com.bitaim.carromaim.cv.GameState;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * FloatingOverlayService — v8.4 Low-End Optimised
 *
 * Changes vs v8.3:
 *  § STABLE_FRAMES_NEEDED 10 → 6 (fires ~200 ms sooner after board settles)
 *  § STABLE_THRESH_PX 20 → 40 (CV jitter 5–20 px no longer resets counter)
 *  § dismissPopup uses named Runnable (bug-fix: no longer cancels physics posts)
 *  § Low-end flag forwarded to CarromAI.setLowEndMode()
 */
public class FloatingOverlayService extends Service {

    private static final String TAG        = "AlQiyadaOverlay";
    private static final String CHANNEL_ID = "aimxassist_channel";
    private static final int    NOTIF_ID   = 1001;

    private static final int   STABLE_FRAMES_NEEDED = 6;
    private static final int   PREFETCH_FRAMES      = 2;
    private static final float STABLE_THRESH_PX     = 40f;
    private static final long  SHOOT_COOLDOWN_MS    = 1800L;

    public static volatile FloatingOverlayService INSTANCE;

    private WindowManager  windowManager;
    private View           floatingBtnView;
    private AimOverlayView aimOverlayView;
    private View           popupView;
    private WindowManager.LayoutParams floatingBtnParams, overlayParams, popupParams;

    private float touchStartX, touchStartY;
    private int   viewStartX,  viewStartY;
    private long  touchDownMs;

    private boolean overlayVisible = true;
    private boolean popupShowing   = false;

    private volatile boolean autoPlayEnabled = false;
    private int     stableFrames    = 0;
    private float   lastStrikerX    = Float.NaN, lastStrikerY = Float.NaN;
    private long    lastShootTimeMs = 0L;
    private int     autoPlayDelayMs = 1800;

    private final ExecutorService physicsThread = Executors.newSingleThreadExecutor();
    private volatile Future<?>    physicsFuture;
    private volatile CarromAI.AiShot precomputedShot;
    private volatile GameState       precomputedState;
    private final AtomicBoolean      computing = new AtomicBoolean(false);

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private float dp;
    private int   screenWidth;

    private final Runnable dismissPopupRunnable = this::dismissPopup;

    private float shotSensitivity = 1.0f;

    @Nullable @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        INSTANCE = this;
        String savedColor = getSharedPreferences("al_qiyada_settings", MODE_PRIVATE)
                .getString("player_color", "تلقائي");
        CarromAI.setPlayerColor("أسود".equals(savedColor) ? Coin.COLOR_BLACK : Coin.COLOR_WHITE);
        dp = getResources().getDisplayMetrics().density;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        screenWidth = dm.widthPixels;

        // Forward low-end flag to CarromAI
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                CarromAI.setLowEndMode(mi.totalMem < 1536L * 1024 * 1024);
            }
        } catch (Throwable t) { /* ignore */ }

        createNotificationChannel();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else
            startForeground(NOTIF_ID, buildNotification());

        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        setupAimOverlay();
        setupFloatingButton();
    }

    // ── Floating button ───────────────────────────────────────────────────────

    private void setupFloatingButton() {
        floatingBtnView = LayoutInflater.from(this).inflate(R.layout.view_floating_button, null);
        floatingBtnParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        floatingBtnParams.gravity = Gravity.TOP | Gravity.START;
        floatingBtnParams.x = 16; floatingBtnParams.y = 280;

        floatingBtnView.setOnTouchListener(new View.OnTouchListener() {
            boolean wasDrag;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        touchStartX=e.getRawX(); touchStartY=e.getRawY();
                        viewStartX=floatingBtnParams.x; viewStartY=floatingBtnParams.y;
                        touchDownMs=System.currentTimeMillis(); wasDrag=false; return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx=e.getRawX()-touchStartX, dy=e.getRawY()-touchStartY;
                        if (Math.abs(dx)>8||Math.abs(dy)>8) wasDrag=true;
                        floatingBtnParams.x=(int)(viewStartX+dx);
                        floatingBtnParams.y=(int)(viewStartY+dy);
                        try{windowManager.updateViewLayout(floatingBtnView,floatingBtnParams);}catch(Exception ignored){}
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!wasDrag) { if(popupShowing)dismissPopup();else showTogglePopup(); }
                        else snapToEdge();
                        return true;
                }
                return false;
            }
        });
        windowManager.addView(floatingBtnView, floatingBtnParams);
    }

    private void snapToEdge() {
        if (floatingBtnView == null) return;
        int btnW = floatingBtnView.getWidth(); if (btnW == 0) btnW = (int)(52*dp);
        int currentX = floatingBtnParams.x;
        int targetX = (currentX + btnW/2 < screenWidth/2) ? 8 : (screenWidth - btnW - 8);
        if (currentX == targetX) return;
        ValueAnimator anim = ValueAnimator.ofInt(currentX, targetX);
        anim.setDuration(250); anim.setInterpolator(new DecelerateInterpolator(1.8f));
        anim.addUpdateListener(a -> {
            floatingBtnParams.x = (int) a.getAnimatedValue();
            try{windowManager.updateViewLayout(floatingBtnView,floatingBtnParams);}catch(Exception ignored){}
        });
        anim.start();
    }

    // ── Toggle popup ──────────────────────────────────────────────────────────

    private int gold() { return Color.rgb(224, 177, 58); }
    private int black() { return Color.rgb(8, 7, 5); }

    private GradientDrawable goldPanel(int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusDp * dp);
        d.setStroke(Math.max(1, (int)(2 * dp)), stroke);
        return d;
    }

    private TextView menuText(String text, int size, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(0xFFFFE7A0);
        t.setTextSize(size);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        t.setPadding((int)(8*dp),(int)(8*dp),(int)(8*dp),(int)(8*dp));
        return t;
    }

    private TextView menuButton(LinearLayout parent, String text, View.OnClickListener click) {
        TextView b = menuText(text, 14, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (int)(49*dp));
        lp.setMargins(0, (int)(5*dp), 0, (int)(5*dp));
        b.setBackground(goldPanel(0xFF100D07, gold(), 13));
        b.setOnClickListener(click);
        parent.addView(b, lp);
        return b;
    }

    private void menuSection(LinearLayout parent, String text) {
        TextView t = menuText(text, 14, true);
        t.setTextColor(gold());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (int)(38*dp));
        lp.topMargin = (int)(5*dp);
        parent.addView(t, lp);
    }

    private void showTogglePopup() {
        if (popupShowing) return;
        popupShowing = true;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setPadding((int)(5*dp),(int)(18*dp),(int)(5*dp),(int)(18*dp));
        root.setBackgroundColor(0xEE030302);

        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setPadding((int)(3*dp),(int)(8*dp),(int)(3*dp),(int)(8*dp));
        sidebar.setBackground(goldPanel(0xFF090806, 0xFF9D7622, 12));
        String[] nav = {"♛\\nالرئيسية","▥\\nالإحصائيات","★\\nالمميزات","◇\\nالاشتراكات","⬟\\nالأمان","☏\\nالدعم"};
        for (String item : nav) {
            TextView n = menuText(item, 11, true);
            n.setTextColor(gold());
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(
                    (int)(66*dp), (int)(65*dp));
            nl.setMargins(0,(int)(3*dp),0,(int)(3*dp));
            n.setBackground(goldPanel(0xFF151006, 0xFF8A651D, 10));
            sidebar.addView(n,nl);
        }
        root.addView(sidebar,new LinearLayout.LayoutParams((int)(70*dp),LinearLayout.LayoutParams.MATCH_PARENT));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding((int)(10*dp),(int)(8*dp),(int)(10*dp),(int)(12*dp));
        panel.setBackground(goldPanel(0xF5090805, 0xFFE0B13A, 18));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setOrientation(LinearLayout.HORIZONTAL);
        TextView brand = menuText("♛  القيادة\\nمساعد الكيرم الذكي",20,true);
        brand.setGravity(Gravity.CENTER);
        header.addView(brand,new LinearLayout.LayoutParams(0,(int)(76*dp),1));
        TextView close = menuText("✕",25,true);
        close.setTextColor(gold());
        close.setBackground(goldPanel(0xFF171006,gold(),12));
        header.addView(close,new LinearLayout.LayoutParams((int)(48*dp),(int)(48*dp)));
        close.setOnClickListener(v -> dismissPopup());
        panel.addView(header);

        TextView account = menuText("♛  حساب القيادة: 2989177177",13,true);
        account.setBackground(goldPanel(0xFF100D07,0xFF9C7626,20));
        panel.addView(account,new LinearLayout.LayoutParams(-1,(int)(42*dp)));

        TextView counts = menuText("القطع المتبقية: يتم تحديثها عند اكتشاف اللوحة",12,false);
        panel.addView(counts);
        TextView status = menuText(ScreenCaptureService.INSTANCE == null
                ? "مشاركة الشاشة متوقفة — اضغط لتشغيل التحليل"
                : "تحليل الشاشة يعمل",12,true);
        status.setTextColor(ScreenCaptureService.INSTANCE == null ? 0xFFFFC45C : 0xFF7EDB8A);
        panel.addView(status);

        menuButton(panel,"▶  تشغيل التحليل",v -> {
            try {
                Intent i = new Intent(this, com.bitaim.carromaim.capture.MediaProjectionRequestActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                dismissPopup();
            } catch (Exception e) {
                Toast.makeText(this,"تعذر فتح إذن تحليل الشاشة",Toast.LENGTH_LONG).show();
            }
        });
        menuButton(panel,"◎  تحديد التصويب: " + (overlayVisible ? "يعمل" : "متوقف"),v -> {
            toggleAimOverlay();
            dismissPopup();
        });
        TextView auto = menuButton(panel,(autoPlayEnabled ? "⏻  إيقاف" : "⟳  تشغيل") + " اللعب التلقائي" +
                (autoPlayEnabled ? "  • يعمل" : "  • متوقف"),v -> {
            if (!AutoShootService.isReady() || ScreenCaptureService.INSTANCE == null) {
                Toast.makeText(this,"فعّل تحليل الشاشة وإمكانية الوصول أولاً",Toast.LENGTH_LONG).show();
                return;
            }
            setAutoPlay(!autoPlayEnabled);
            dismissPopup();
        });
        if (autoPlayEnabled) auto.setTextColor(0xFF8FE6A0);
        menuButton(panel,"◉  إظهار / إخفاء المسار المتوقع",v -> {
            toggleAimOverlay();
            dismissPopup();
        });

        menuSection(panel,"موقع اللاعب (أنت)");
        LinearLayout positions = new LinearLayout(this);
        positions.setOrientation(LinearLayout.HORIZONTAL);
        String[] pos = {"تلقائي","بالأسفل","بالأعلى"};
        for (String p : pos) {
            TextView b = menuText(p,12,true);
            b.setBackground(goldPanel(0xFF151006,0xFFB58A2C,18));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0,(int)(43*dp),1);
            bp.setMargins((int)(2*dp),0,(int)(2*dp),0);
            positions.addView(b,bp);
            b.setOnClickListener(v -> {
                String side = p.equals("بالأسفل") ? "bottom" : p.equals("بالأعلى") ? "top" : "auto";
                if (ScreenCaptureService.INSTANCE != null) ScreenCaptureService.INSTANCE.setPlayerSide(side);
                getSharedPreferences("al_qiyada_settings", MODE_PRIVATE).edit().putString("player_side", side).apply();
                Toast.makeText(this,"تم ضبط موقع اللاعب: "+p,Toast.LENGTH_SHORT).show();
            });
        }
        panel.addView(positions);

        menuSection(panel,"لون قطعتك");
        LinearLayout colors = new LinearLayout(this);
        colors.setOrientation(LinearLayout.HORIZONTAL);
        String[] choices = {"تلقائي","أبيض","أسود"};
        for (String choice : choices) {
            TextView b = menuText(choice,12,true);
            b.setBackground(goldPanel(0xFF151006,0xFFB58A2C,18));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0,(int)(48*dp),1);
            bp.setMargins((int)(2*dp),0,(int)(2*dp),0);
            colors.addView(b,bp);
            b.setOnClickListener(v -> {
                int color = choice.equals("أسود") ? Coin.COLOR_BLACK : Coin.COLOR_WHITE;
                CarromAI.setPlayerColor(color);
                getSharedPreferences("al_qiyada_settings", MODE_PRIVATE).edit().putString("player_color", choice).apply();
                Toast.makeText(this,"تم ضبط لون قطعتك: "+choice,Toast.LENGTH_SHORT).show();
            });
        }
        panel.addView(colors);

        menuButton(panel,"●  تسجيل الشاشة فيديو",v ->
                Toast.makeText(this,"تسجيل الفيديو يحتاج تفعيل خدمة تسجيل الشاشة",Toast.LENGTH_LONG).show());
        menuButton(panel,overlayVisible ? "◉  إخفاء الأيقونة / المسار" : "◉  إظهار الأيقونة / المسار",v -> {
            toggleAimOverlay();
            dismissPopup();
        });
        menuButton(panel,"⏻  فتح واجهة القيادة",v -> {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
            dismissPopup();
        });

        menuSection(panel,"حالة الصلاحيات الرسمية");
        TextView permissions = menuText(
                (Settings.canDrawOverlays(this) ? "✓ الظهور فوق التطبيقات الأخرى" : "✕ إذن الظهور فوق التطبيقات غير مفعّل")
                + "\\n" + (AutoShootService.isReady() ? "✓ إمكانية الوصول مفعّلة" : "✕ إمكانية الوصول غير مفعّلة")
                + "\\n" + (ScreenCaptureService.INSTANCE != null ? "✓ تحليل الشاشة يعمل" : "✕ تحليل الشاشة متوقف"),12,true);
        permissions.setBackground(goldPanel(0xFF100D07,0xFF9C7626,14));
        panel.addView(permissions,new LinearLayout.LayoutParams(-1,(int)(88*dp)));

        scroll.addView(panel);
        root.addView(scroll,new LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.MATCH_PARENT,1));

        popupView = root;
        popupParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        popupParams.gravity = Gravity.CENTER;
        root.setOnTouchListener((v,e) -> {
            if (e.getAction()==MotionEvent.ACTION_OUTSIDE) { dismissPopup(); return true; }
            return true;
        });
        windowManager.addView(popupView,popupParams);
        root.setAlpha(0f);
        root.animate().alpha(1f).setDuration(180).start();
    }

    private void dismissPopup() {
        if (!popupShowing) return;
        popupShowing = false;
        mainHandler.removeCallbacks(dismissPopupRunnable);
        View pv = popupView;
        if (pv != null) {
            pv.animate().alpha(0f).setDuration(150).withEndAction(() -> {
                try{windowManager.removeView(pv);}catch(Exception ignored){}
            }).start();
        }
        popupView = null;
    }

    // ── Aim overlay ───────────────────────────────────────────────────────────

    private void setupAimOverlay() {
        aimOverlayView = new AimOverlayView(this);
        aimOverlayView.setAutoplaySwipeListener(
            (fromX, fromY, toX, toY, durationMs, powerFrac) -> {
                AutoShootService svc = AutoShootService.INSTANCE;
                if (svc == null) return;
                svc.shoot(fromX, fromY, toX, toY, Math.min(1.0f, Math.max(0.35f, powerFrac)));
            });
        overlayParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        |WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        |WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        |WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        |WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        aimOverlayView.setVisibility(View.VISIBLE);
        windowManager.addView(aimOverlayView, overlayParams);
    }

    // ── External API ──────────────────────────────────────────────────────────

    public void setShotMode(String mode)        { if (aimOverlayView!=null) aimOverlayView.setShotMode(mode); }
    public void setMarginOffset(float dx,float dy) {}
    public void setSensitivity(float v)         { shotSensitivity = Math.max(0.3f, Math.min(3.0f, v)); }
    public void setAutoPlayDelay(int ms)        { autoPlayDelayMs = Math.max(500, ms); }

    public void onDetectedState(GameState s) {
        if (s == null || !s.isValid() || s.coins == null || s.coins.isEmpty()) return;
        if (aimOverlayView != null) {
            aimOverlayView.setDetectedState(s);
            if (!overlayVisible) { overlayVisible=true; aimOverlayView.setVisibility(View.VISIBLE); }
        }
        if (autoPlayEnabled && s.striker != null) handleAutoPlay(s);
    }

    public void shootNow() {
        AutoShootService acc = AutoShootService.INSTANCE;
        if (acc == null) { Log.w(TAG, "shootNow: accessibility not connected"); return; }
        AimOverlayView.BestShot best = (aimOverlayView!=null)?aimOverlayView.getLastBestShot():null;
        if (best == null) { Log.w(TAG, "shootNow: no live shot cached"); return; }
        Log.i(TAG, "shootNow: dispatching");
        acc.shoot(best.strikerX, best.strikerY, best.targetX, best.targetY, best.powerFrac);
    }

    public void setAutoPlay(boolean enabled) {
        autoPlayEnabled = enabled;
        stableFrames = 0; lastStrikerX = Float.NaN; lastStrikerY = Float.NaN;
        precomputedShot = null;
        if (!enabled && physicsFuture != null) physicsFuture.cancel(true);
        Log.i(TAG, "AutoPlay " + (enabled?"ON":"OFF"));
    }

    public boolean isAutoPlayEnabled() { return autoPlayEnabled; }

    public void toggleAimOverlay() {
        overlayVisible = !overlayVisible;
        if (aimOverlayView != null) {
            aimOverlayView.setVisibility(overlayVisible?View.VISIBLE:View.GONE);
        }
    }

    // ── Stability-based autoplay ──────────────────────────────────────────────

    private void handleAutoPlay(GameState s) {
        if (!AutoShootService.isReady()) return;
        long now = System.currentTimeMillis();
        long minGap = Math.max(SHOOT_COOLDOWN_MS, autoPlayDelayMs);
        if (now - lastShootTimeMs < minGap) return;

        float sx = s.striker.pos.x, sy = s.striker.pos.y;
        if (!Float.isNaN(lastStrikerX)) {
            float moved = (float)Math.sqrt((sx-lastStrikerX)*(sx-lastStrikerX)+(sy-lastStrikerY)*(sy-lastStrikerY));
            if (moved > STABLE_THRESH_PX) {
                stableFrames=0; precomputedShot=null;
                if (physicsFuture!=null) physicsFuture.cancel(true);
                computing.set(false);
            } else { stableFrames++; }
        }
        lastStrikerX = sx; lastStrikerY = sy;

        if (stableFrames == PREFETCH_FRAMES && computing.compareAndSet(false, true)) {
            final GameState snapshot = s;
            physicsFuture = physicsThread.submit(() -> {
                try {
                    CarromAI.AiShot shot = CarromAI.findBestShotPhysics(snapshot);
                    precomputedShot  = shot;
                    precomputedState = snapshot;
                    if (aimOverlayView!=null&&shot!=null)
                        mainHandler.post(()->aimOverlayView.setPhysicsBestShot(shot,snapshot));
                } catch (Exception e) {
                    Log.w(TAG, "Physics computation failed: " + e.getMessage());
                } finally { computing.set(false); }
            });
        }

        if (stableFrames < STABLE_FRAMES_NEEDED) return;

        CarromAI.AiShot physShot = precomputedShot;
        AutoShootService acc = AutoShootService.INSTANCE;
        if (acc == null) return;

        if (physShot != null) {
            float dx = physShot.ghostPos.x - s.striker.pos.x;
            float dy = physShot.ghostPos.y - s.striker.pos.y;
            float toX = s.striker.pos.x + dx * 1.20f;
            float toY = s.striker.pos.y + dy * 1.20f;
            float pwr = Math.min(1.0f, Math.max(0.35f, physShot.powerFrac * shotSensitivity));
            Log.i(TAG, String.format("AutoPlay PHYSICS: stable=%d pwr=%.2f", stableFrames, pwr));
            acc.shoot(s.striker.pos.x, s.striker.pos.y, toX, toY, pwr);
        } else {
            AimOverlayView.BestShot best = (aimOverlayView!=null)?aimOverlayView.getLastBestShot():null;
            if (best == null) return;
            Log.i(TAG, String.format("AutoPlay GEO FALLBACK: stable=%d pwr=%.2f", stableFrames, best.powerFrac));
            acc.shoot(best.strikerX, best.strikerY, best.targetX, best.targetY, best.powerFrac * shotSensitivity);
        }

        lastShootTimeMs = now; stableFrames = 0; precomputedShot = null; precomputedState = null;
    }

    private void toggleAutoPlayFromPopup() {
        if (!AutoShootService.isReady() || ScreenCaptureService.INSTANCE == null) {
            Log.w(TAG, "Autoplay requires live screen capture and accessibility");
            return;
        }
        setAutoPlay(!autoPlayEnabled);
    }

    // ── Notification ──────────────────────────────────────────────────────────

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "القيادة • المساعد الذكي", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("نافذة المساعدة العائمة قيد التشغيل");
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        int piFlags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0;
        Intent stopIntent = new Intent(this, FloatingOverlayService.class); stopIntent.setAction("ACTION_STOP");
        PendingIntent stopPi = PendingIntent.getService(this, 0, stopIntent, piFlags);
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 1, openIntent, piFlags);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("القيادة — المساعد الذكي")
                .setContentText("مساعد الكيرم يعمل في الخلفية")
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(openPi)
                .addAction(0, "إيقاف", stopPi)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "ACTION_STOP".equals(intent.getAction())) stopSelf();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy(); INSTANCE = null;
        physicsThread.shutdownNow();
        dismissPopup();
        try{if(floatingBtnView!=null)windowManager.removeView(floatingBtnView);}catch(Exception ignored){}
        try{if(aimOverlayView!=null)windowManager.removeView(aimOverlayView);}catch(Exception ignored){}
    }
}
