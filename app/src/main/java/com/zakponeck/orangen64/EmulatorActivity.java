package com.zakponeck.orangen64;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.*;
import android.net.Uri;
import android.provider.MediaStore;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

public class EmulatorActivity extends Activity implements SurfaceHolder.Callback {
    String romPath, gameName;
    SurfaceView surfaceView;
    boolean started = false;
    volatile boolean audioRun = false, audioPaused = false;
    Thread audioThread;
    TextView status;
    // Pausa por dos motivos independientes: menu abierto y app en segundo plano.
    // El juego solo sigue cuando ninguno de los dos esta activo.
    boolean menuPaused = false, lifecyclePaused = false;
    final List<Button> touchButtons = new ArrayList<>();
    StickView stick;
    boolean triggerHeld = false;
    int lastHat = 0;
    SharedPreferences prefs;
    String romFileName = "";
    FrameLayout rootLayout;
    final LinkedHashMap<String, View> controlGroups = new LinkedHashMap<>();
    boolean editingControls = false;
    View editBar;
    final LinkedHashMap<String, View> hideViews = new LinkedHashMap<>();
    final LinkedHashMap<String, String> hideLabels = new LinkedHashMap<>();
    final Map<String, Integer> hideIds = new HashMap<>();
    float controlScale = 1f;
    // grabacion GIF/MP4
    volatile boolean recording = false;
    String recordKind = "";
    Thread recordThread;
    TextView recLabel;
    File lastCapture;
    // estadisticas de tiempo jugado
    final Handler tickHandler = new Handler(Looper.getMainLooper());
    long lastTick = 0;
    final Runnable ticker = new Runnable() {
        public void run() {
            long now = System.currentTimeMillis();
            if (started && !menuPaused && !lifecyclePaused && lastTick > 0) {
                long add = (now - lastTick) / 1000;
                if (add > 0 && add < 3600)
                    prefs.edit().putLong("secs_" + romFileName,
                        prefs.getLong("secs_" + romFileName, 0) + add).apply();
            }
            lastTick = now;
            tickHandler.postDelayed(this, 5000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        romPath = getIntent().getStringExtra("rom");
        gameName = getIntent().getStringExtra("name"); if (gameName == null) gameName = "Juego";
        prefs = getSharedPreferences("orange-n64", MODE_PRIVATE);
        romFileName = romPath == null ? "" : new File(romPath).getName();
        controlScale = prefs.getFloat("ctrlscale_" + romFileName, 1f);
        if (controlScale < 0.6f || controlScale > 1.4f) controlScale = 1f;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        rootLayout = root;
        root.setBackgroundColor(0xFF0D0602);
        surfaceView = new SurfaceView(this);
        surfaceView.getHolder().addCallback(this);
        root.addView(surfaceView, new FrameLayout.LayoutParams(-1, -1));
        status = new TextView(this);
        status.setText("Cargando " + gameName + "…");
        status.setTextColor(0xFFFFF3E6); status.setTextSize(17);
        status.setGravity(Gravity.CENTER);
        root.addView(status, new FrameLayout.LayoutParams(-1, -1));
        root.addView(controls());
        applyHidden();
        recLabel = new TextView(this);
        recLabel.setTextColor(0xFFFFFFFF); recLabel.setTextSize(15);
        recLabel.setBackgroundColor(0xAA7A0000); recLabel.setPadding(dp(14), dp(6), dp(14), dp(6));
        recLabel.setVisibility(View.GONE);
        FrameLayout.LayoutParams recLp = new FrameLayout.LayoutParams(-2, -2);
        recLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL; recLp.setMargins(0, dp(52), 0, 0);
        root.addView(recLabel, recLp);
        setContentView(root);
        lastTick = System.currentTimeMillis();
        tickHandler.postDelayed(ticker, 5000);
        hideBars();
    }
    void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) hideBars(); }

    void applyPause() {
        boolean p = menuPaused || lifecyclePaused;
        audioPaused = p;
        if (started) Native.setPaused(p);
        if (p) clearTouchInput();
    }
    void clearTouchInput() {
        for (Button b : touchButtons) { b.setAlpha(1f); b.setTag(null); }
        if (stick != null) stick.resetKnob();
        if (started) Native.clearInput();
    }

    public void surfaceCreated(SurfaceHolder h) {
        if (started) { Native.attachSurface(h.getSurface()); return; }
        started = true;
        File core = new File(getApplicationInfo().nativeLibraryDir, "libmupen64plus.so");
        File sys = new File(getFilesDir(), "system"); sys.mkdirs();
        File save = new File(getFilesDir(), "saves"); save.mkdirs();
        int res = prefs.getInt("res_" + romFileName, -1);
        if (res < 0 || res > 2) res = prefs.getInt("res", 1);
        if (res < 0 || res > 2) res = 1;
        int prof = prefs.getInt("prof_" + romFileName, 0);
        int skip = prefs.getInt("skip_" + romFileName, 0);
        int w = res == 0 ? 320 : res == 2 ? 960 : 640;
        int hh = res == 0 ? 240 : res == 2 ? 720 : 480;
        boolean ok = Native.start(h.getSurface(), core.getAbsolutePath(), romPath,
            sys.getAbsolutePath(), save.getAbsolutePath(), w, hh, prof, skip);
        if (!ok) { status.setText("No se pudo iniciar el núcleo."); return; }
        applyPause();
        startAudio();
        new Thread(() -> {
            for (int i = 0; i < 300; i++) {
                int s = Native.status();
                if (s == 1) { runOnUiThread(() -> status.setVisibility(View.GONE)); applyCheats(false); return; }
                if (s == -1) {
                    runOnUiThread(() -> status.setText("El juego no cargó. Revisa que sea un archivo .z64/.n64/.v64 válido.\n\nToca ☰ Menú → Salir."));
                    return;
                }
                try { Thread.sleep(100); } catch (InterruptedException ignored) {}
            }
            runOnUiThread(() -> { if (Native.status() == 0) status.setText("Sigue cargando… si no arranca, sal con ☰ Menú → Salir."); });
        }).start();
    }
    public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) {}
    // Android destruye la Surface al ir a inicio/recientes: solo se desacopla la
    // ventana, el juego NO se reinicia; al volver se acopla la nueva Surface.
    public void surfaceDestroyed(SurfaceHolder h) { if (started) Native.detachSurface(); }

    void startAudio() {
        audioRun = true;
        audioThread = new Thread(() -> {
            int rate = 44100;
            for (int i = 0; i < 50 && Native.status() == 0 && audioRun; i++)
                try { Thread.sleep(100); } catch (InterruptedException ignored) {}
            if (!audioRun || Native.status() == -1) return;
            if (Native.sampleRate() > 8000) rate = Native.sampleRate();
            int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, rate,
                AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT,
                Math.max(min, 16384), AudioTrack.MODE_STREAM);
            if (track.getState() != AudioTrack.STATE_INITIALIZED) { track.release(); return; }
            track.play();
            boolean trackPaused = false;
            short[] buf = new short[4096];
            while (audioRun) {
                if (audioPaused) {
                    if (!trackPaused) { track.pause(); track.flush(); trackPaused = true; }
                    try { Thread.sleep(30); } catch (InterruptedException ignored) {}
                    continue;
                }
                if (trackPaused) { track.play(); trackPaused = false; }
                int n = Native.drainAudio(buf);
                if (n > 0) {
                    int off = 0;
                    while (off < n && audioRun && !audioPaused) {
                        int wrote = track.write(buf, off, n - off, AudioTrack.WRITE_NON_BLOCKING);
                        if (wrote < 0) { off = n; break; } // error de salida: no girar en bucle
                        if (wrote == 0) {
                            try { Thread.sleep(4); } catch (InterruptedException ignored) {}
                        } else off += wrote;
                    }
                } else try { Thread.sleep(8); } catch (InterruptedException ignored) {}
            }
            try { track.stop(); } catch (IllegalStateException ignored) {}
            track.release();
        });
        audioThread.start();
    }
    void stopAll() {
        if (!started) return;
        started = false; audioRun = false;
        Native.stop();
        if (audioThread != null) {
            try { audioThread.join(1500); } catch (InterruptedException ignored) {}
            audioThread = null;
        }
    }
    @Override protected void onPause() { super.onPause(); lifecyclePaused = true; applyPause(); }
    @Override protected void onResume() { super.onResume(); lifecyclePaused = false; applyPause(); hideBars(); }
    @Override protected void onDestroy() {
        tickHandler.removeCallbacks(ticker);
        recording = false;
        stopAll(); super.onDestroy();
    }

    // ---------- mando fisico (gamepad Bluetooth/USB) ----------
    static int gamepadButton(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_A: return Native.B;      // A del N64
            case KeyEvent.KEYCODE_BUTTON_B: return Native.Y;      // B del N64
            case KeyEvent.KEYCODE_BUTTON_X: return Native.X;      // C arriba
            case KeyEvent.KEYCODE_BUTTON_Y: return Native.A;      // C abajo
            case KeyEvent.KEYCODE_BUTTON_L1: return Native.SELECT; // L
            case KeyEvent.KEYCODE_BUTTON_R1: return Native.R2;    // R
            case KeyEvent.KEYCODE_BUTTON_L2: return Native.L2;    // Z
            case KeyEvent.KEYCODE_BUTTON_R2: return Native.L2;    // Z tambien
            case KeyEvent.KEYCODE_DPAD_UP: return Native.UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return Native.DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return Native.LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return Native.RIGHT;
            case KeyEvent.KEYCODE_BUTTON_START: return Native.START;
            default: return -1;
        }
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int id = gamepadButton(e.getKeyCode());
        if (id >= 0 && started) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) Native.setButton(id, true);
            else if (e.getAction() == KeyEvent.ACTION_UP) Native.setButton(id, false);
            return true;
        }
        if (e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_SELECT
                && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) { menu(); return true; }
        return super.dispatchKeyEvent(e);
    }
    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if (started && (e.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                && e.getAction() == MotionEvent.ACTION_MOVE) {
            float x = e.getAxisValue(MotionEvent.AXIS_X), y = e.getAxisValue(MotionEvent.AXIS_Y);
            float hatX = e.getAxisValue(MotionEvent.AXIS_HAT_X), hatY = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
            if (Math.abs(x) < 0.18f) x = 0;
            if (Math.abs(y) < 0.18f) y = 0;
            Native.setAnalog((int) (x * 32767), (int) (y * 32767));
            // cruceta del mando: solo se escribe cuando cambia, para no pisar el tactil
            int hat = (hatX < -0.5f ? 1 : 0) | (hatX > 0.5f ? 2 : 0) | (hatY < -0.5f ? 4 : 0) | (hatY > 0.5f ? 8 : 0);
            if (hat != lastHat) {
                lastHat = hat;
                Native.setButton(Native.LEFT, (hat & 1) != 0);
                Native.setButton(Native.RIGHT, (hat & 2) != 0);
                Native.setButton(Native.UP, (hat & 4) != 0);
                Native.setButton(Native.DOWN, (hat & 8) != 0);
            }
            // gatillos analogicos como Z (solo se suelta lo que el gatillo pulso)
            float lt = e.getAxisValue(MotionEvent.AXIS_LTRIGGER);
            float rt = e.getAxisValue(MotionEvent.AXIS_RTRIGGER);
            boolean trig = lt > 0.3f || rt > 0.3f;
            if (trig) { triggerHeld = true; Native.setButton(Native.L2, true); }
            else if (triggerHeld) { triggerHeld = false; Native.setButton(Native.L2, false); }
            return true;
        }
        return super.onGenericMotionEvent(e);
    }

    // ---------- controles ----------
    View controls() {
        FrameLayout c = new FrameLayout(this);
        // stick analogico izquierda
        stick = new StickView(this);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(dp(150), dp(150));
        sp.gravity = Gravity.BOTTOM | Gravity.LEFT; sp.setMargins(dp(18), 0, 0, dp(28));
        c.addView(stick, sp);
        controlGroups.put("stick", stick);
        hideViews.put("STICK", stick); hideLabels.put("STICK", "Stick analógico");
        // cruceta encima del stick
        LinearLayout dpad = new LinearLayout(this); dpad.setOrientation(LinearLayout.VERTICAL);
        dpad.setGravity(Gravity.CENTER);
        dpad.addView(btn("▲", Native.UP, 52));
        LinearLayout mid = new LinearLayout(this);
        mid.addView(btn("◀", Native.LEFT, 52)); mid.addView(btn("▶", Native.RIGHT, 52));
        dpad.addView(mid);
        dpad.addView(btn("▼", Native.DOWN, 52));
        FrameLayout.LayoutParams dpLp = new FrameLayout.LayoutParams(-2, -2);
        dpLp.gravity = Gravity.TOP | Gravity.LEFT; dpLp.setMargins(dp(14), dp(54), 0, 0);
        c.addView(dpad, dpLp);
        controlGroups.put("dpad", dpad);
        // L / R / Z arriba
        LinearLayout shoulders = new LinearLayout(this);
        shoulders.addView(btn("L", Native.SELECT, 64));
        shoulders.addView(btn("Z", Native.L2, 64));
        shoulders.addView(btn("R", Native.R2, 64));
        FrameLayout.LayoutParams shLp = new FrameLayout.LayoutParams(-2, -2);
        shLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL; shLp.setMargins(0, dp(10), 0, 0);
        c.addView(shoulders, shLp);
        controlGroups.put("shoulders", shoulders);
        // A / B derecha abajo
        FrameLayout ab = new FrameLayout(this);
        View aBtn = btn("A", Native.B, 84); aBtn.setBackground(circle(0xCC1E6FD9));
        View bBtn = btn("B", Native.Y, 72); bBtn.setBackground(circle(0xCC2E9E4F));
        FrameLayout.LayoutParams aLp = new FrameLayout.LayoutParams(dp(84), dp(84));
        aLp.gravity = Gravity.BOTTOM | Gravity.RIGHT; aLp.setMargins(0, 0, dp(26), dp(30));
        FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(dp(72), dp(72));
        bLp.gravity = Gravity.BOTTOM | Gravity.RIGHT; bLp.setMargins(0, 0, dp(118), dp(96));
        ab.addView(bBtn, bLp); ab.addView(aBtn, aLp);
        FrameLayout.LayoutParams abLp = new FrameLayout.LayoutParams(dp(210), dp(190));
        abLp.gravity = Gravity.BOTTOM | Gravity.RIGHT;
        c.addView(ab, abLp);
        controlGroups.put("ab", ab);
        // botones C amarillos en rombo, encima de A/B
        FrameLayout cbox = new FrameLayout(this);
        addC(cbox, "C▲", Native.X, 44, 0);
        addC(cbox, "C▼", Native.A, 44, 88);
        addC(cbox, "C◀", Native.L, 0, 44);
        addC(cbox, "C▶", Native.R, 88, 44);
        FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(dp(132), dp(132));
        cLp.gravity = Gravity.BOTTOM | Gravity.RIGHT; cLp.setMargins(0, 0, dp(30), dp(150));
        c.addView(cbox, cLp);
        controlGroups.put("cbox", cbox);
        // Start + menu
        LinearLayout bottom = new LinearLayout(this);
        bottom.addView(btn("START", Native.START, 76));
        Button menu = new Button(this); menu.setText("☰ Menú"); menu.setTextColor(0xFFFFF3E6);
        menu.setBackground(pill(0xAA2A1507)); menu.setOnClickListener(v -> menu());
        bottom.addView(menu);
        FrameLayout.LayoutParams btLp = new FrameLayout.LayoutParams(-2, -2);
        btLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL; btLp.setMargins(0, 0, 0, dp(14));
        c.addView(bottom, btLp);
        controlGroups.put("bottom", bottom);
        applyControlLayout();
        return c;
    }
    void addC(FrameLayout box, String t, int id, int x, int y) {
        View v = btn(t, id, 44); v.setBackground(circle(0xCCF2C230));
        ((Button) v).setTextColor(0xFF3A2A00);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(44), dp(44));
        lp.setMargins(dp(x), dp(y), 0, 0);
        box.addView(v, lp);
    }
    Button btn(String t, int id, int size) {
        Button b = new Button(this); b.setText(t); b.setTextColor(0xFFFFF3E6); b.setAllCaps(false);
        b.setBackground(circle(0x993A1D08));
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        touchButtons.add(b);
        hideViews.put(t, b); hideIds.put(t, id);
        hideLabels.put(t, t.equals("▲") ? "Cruceta ▲" : t.equals("▼") ? "Cruceta ▼"
            : t.equals("◀") ? "Cruceta ◀" : t.equals("▶") ? "Cruceta ▶"
            : t.equals("START") ? "START" : "Botón " + t);
        // Multitactil por puntero: el boton sigue pulsado mientras quede algun
        // dedo encima y se suelta al levantar el ultimo (o al cancelar).
        b.setOnTouchListener((v, e) -> {
            @SuppressWarnings("unchecked")
            Set<Integer> pointers = (Set<Integer>) v.getTag();
            if (pointers == null) { pointers = new HashSet<>(); v.setTag(pointers); }
            int action = e.getActionMasked();
            int pid = e.getPointerId(e.getActionIndex());
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                pointers.add(pid);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
                pointers.remove(pid);
            } else if (action == MotionEvent.ACTION_CANCEL) {
                pointers.clear();
            } else if (action == MotionEvent.ACTION_MOVE) {
                int i = e.findPointerIndex(pid);
                if (i >= 0) {
                    boolean inside = e.getX(i) >= -dp(14) && e.getY(i) >= -dp(14)
                        && e.getX(i) <= v.getWidth() + dp(14) && e.getY(i) <= v.getHeight() + dp(14);
                    if (inside) pointers.add(pid); else pointers.remove(pid);
                }
            }
            boolean pressed = !pointers.isEmpty();
            Native.setButton(id, pressed);
            v.setAlpha(pressed ? 0.65f : 1f);
            return true;
        });
        return b;
    }
    GradientDrawable circle(int color) {
        GradientDrawable g = new GradientDrawable(); g.setShape(GradientDrawable.OVAL); g.setColor(color);
        g.setStroke(dp(2), 0x66FFB25E); return g;
    }
    GradientDrawable pill(int color) {
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(20));
        g.setStroke(dp(1), 0x66FFB25E); return g;
    }
    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    class StickView extends View {
        float cx, cy, kx, ky; int activePointer = -1;
        StickView(Context ctx) { super(ctx); }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            cx = w / 2f; cy = h / 2f; if (activePointer < 0) { kx = cx; ky = cy; }
        }
        void resetKnob() { activePointer = -1; kx = cx; ky = cy; invalidate(); }
        @Override protected void onDraw(Canvas canvas) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0x663A1D08); canvas.drawCircle(cx, cy, cx - dp(4), p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2)); p.setColor(0x66FFB25E);
            canvas.drawCircle(cx, cy, cx - dp(4), p);
            p.setStyle(Paint.Style.FILL); p.setColor(0xCCFF7A00);
            canvas.drawCircle(kx, ky, dp(30), p);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            float r = Math.max(1f, cx - dp(34));
            int action = e.getActionMasked();
            if ((action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN)
                    && activePointer < 0) {
                activePointer = e.getPointerId(e.getActionIndex());
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                int pid = e.getPointerId(e.getActionIndex());
                if (action == MotionEvent.ACTION_CANCEL || pid == activePointer) {
                    activePointer = -1; kx = cx; ky = cy;
                    Native.setAnalog(0, 0); invalidate();
                }
                return true;
            }
            if (activePointer < 0) return true;
            int idx = e.findPointerIndex(activePointer);
            if (idx < 0) { resetKnob(); Native.setAnalog(0, 0); return true; }
            float dx = e.getX(idx) - cx, dy = e.getY(idx) - cy;
            float len = (float) Math.hypot(dx, dy);
            if (len > r) { dx *= r / len; dy *= r / len; len = r; }
            kx = cx + dx; ky = cy + dy;
            // zona muerta pequena con reescalado, para que no derive solo
            float mag = len / r, dead = 0.10f;
            if (mag <= dead) Native.setAnalog(0, 0);
            else {
                float scale = (mag - dead) / (1f - dead) / mag;
                Native.setAnalog((int) (dx / r * scale * 32767), (int) (dy / r * scale * 32767));
            }
            invalidate(); return true;
        }
    }

    // ---------- menu ----------
    void menu() {
        if (menuPaused || editingControls) return;
        menuPaused = true; applyPause();
        new AlertDialog.Builder(this).setTitle("🍊 " + gameName)
            .setItems(new CharSequence[]{
                "↺ Reiniciar juego", "💾 Guardar estado", "📂 Cargar estado",
                "📸 Captura PNG", "🎞 Grabar GIF (10 s)", "🎬 Grabar MP4 (10 s)",
                "✨ Trucos GameShark", "🎛 Mover/tamaño de controles",
                "✏️ Ocultar/mostrar botón por botón",
                "📤 Compartir estado", "📤 Compartir captura",
                "▶ Seguir jugando", "🚪 Salir"}, (d, w) -> {
                if (recording && (w == 4 || w == 5)) { stopRecording(); return; }
                switch (w) {
                    case 0: confirmRestart(); break;
                    case 1: stateSlots(0); break;
                    case 2: stateSlots(1); break;
                    case 3: capturePng(false); break;
                    case 4: startRecording("gif"); break;
                    case 5: startRecording("mp4"); break;
                    case 6: showCheats(); break;
                    case 7: editControls(); break;
                    case 8: hideDialog(); break;
                    case 9: stateSlots(2); break;
                    case 10: capturePng(true); break;
                    case 11: menuPaused = false; applyPause(); break;
                    default: finish();
                }
            })
            .setOnCancelListener(d -> { menuPaused = false; applyPause(); })
            .show();
    }
    Set<String> hiddenSet() {
        Set<String> out = new LinkedHashSet<>();
        String v = prefs.getString("hidden_" + romFileName, "");
        if (v != null && !v.isEmpty()) for (String k : v.split(",")) if (!k.isEmpty()) out.add(k);
        return out;
    }
    void applyHidden() {
        Set<String> h = hiddenSet();
        for (Map.Entry<String, View> e : hideViews.entrySet()) {
            boolean hid = h.contains(e.getKey());
            e.getValue().setVisibility(hid ? View.INVISIBLE : View.VISIBLE);
            e.getValue().setEnabled(!hid);
            if (hid) {
                Integer id = hideIds.get(e.getKey());
                if (id != null && started) Native.setButton(id, false);
                if (e.getValue() instanceof Button) { e.getValue().setTag(null); e.getValue().setAlpha(1f); }
            }
        }
        if (h.contains("STICK") && stick != null) { stick.resetKnob(); if (started) Native.setAnalog(0, 0); }
    }
    void hideDialog() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(6));
        TextView note = new TextView(this); note.setTextSize(13);
        note.setText("Toca para ocultar o mostrar cada botón. El oculto no se dibuja ni recibe toques y al mostrarlo vuelve a su sitio y tamaño exactos. Se guarda para este juego. El botón ☰ Menú nunca se oculta.");
        note.setPadding(0, dp(4), 0, dp(10)); box.addView(note);
        final Map<String, Button> toggles = new LinkedHashMap<>();
        Button showAll = new Button(this); showAll.setText("👁 Mostrar todos"); showAll.setAllCaps(false);
        showAll.setOnClickListener(v -> {
            prefs.edit().putString("hidden_" + romFileName, "").apply(); applyHidden();
            for (Button tb : toggles.values()) tb.setText("👁 Visible");
        });
        box.addView(showAll, new LinearLayout.LayoutParams(-1, dp(48)));
        for (Map.Entry<String, String> e : hideLabels.entrySet()) {
            final String key = e.getKey();
            LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(0, dp(3), 0, dp(3));
            TextView lab = new TextView(this); lab.setText(e.getValue()); lab.setTextSize(16);
            row.addView(lab, new LinearLayout.LayoutParams(0, -2, 1));
            Button tb = new Button(this); tb.setAllCaps(false);
            tb.setText(hiddenSet().contains(key) ? "🚫 Oculto" : "👁 Visible");
            tb.setOnClickListener(v -> {
                Set<String> h = hiddenSet();
                if (h.contains(key)) h.remove(key); else h.add(key);
                prefs.edit().putString("hidden_" + romFileName, String.join(",", h)).apply();
                applyHidden();
                tb.setText(h.contains(key) ? "🚫 Oculto" : "👁 Visible");
            });
            toggles.put(key, tb);
            row.addView(tb, new LinearLayout.LayoutParams(dp(128), dp(48)));
            box.addView(row);
        }
        ScrollView scroll = new ScrollView(this); scroll.addView(box);
        new AlertDialog.Builder(this).setTitle("✏️ Ocultar/mostrar botón por botón").setView(scroll)
            .setPositiveButton("Listo", (d, w) -> { menuPaused = false; applyPause(); })
            .setOnCancelListener(d -> { menuPaused = false; applyPause(); })
            .show();
    }
    void confirmRestart() {
        new AlertDialog.Builder(this).setTitle("↺ Reiniciar juego")
            .setMessage("El juego vuelve a arrancar. Se conserva tu partida guardada y tus estados; el progreso no guardado se pierde.")
            .setPositiveButton("Reiniciar", (d, w) -> {
                Native.reset(); menuPaused = false; applyPause();
            })
            .setNegativeButton("Cancelar", (d, w) -> { menuPaused = false; applyPause(); })
            .setOnCancelListener(d -> { menuPaused = false; applyPause(); })
            .show();
    }
    File stateFile(int slot) {
        File dir = new File(getFilesDir(), "states"); dir.mkdirs();
        String base = new File(romPath).getName().replaceAll("[^A-Za-z0-9._-]", "_");
        return new File(dir, base + "." + slot + ".state");
    }
    void stateSlots(int mode) { // 0 guardar, 1 cargar, 2 compartir
        CharSequence[] items = new CharSequence[10];
        for (int i = 0; i < 10; i++) {
            File f = stateFile(i + 1);
            items[i] = "Estado " + (i + 1) + (f.exists()
                ? " · " + java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(f.lastModified()))
                : " · vacío");
        }
        new AlertDialog.Builder(this).setTitle(mode == 0 ? "💾 Guardar estado" : mode == 1 ? "📂 Cargar estado" : "📤 Compartir estado")
            .setItems(items, (d, w) -> {
                // El juego sigue en pausa mientras se guarda/carga; se reanuda al terminar.
                if (mode == 0) saveState(w + 1); else if (mode == 1) loadState(w + 1); else shareState(w + 1);
            })
            .setOnCancelListener(d -> { menuPaused = false; applyPause(); })
            .show();
    }
    void resumeAfterState(final String msg) {
        runOnUiThread(() -> {
            menuPaused = false; applyPause();
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        });
    }
    void saveState(int slot) {
        new Thread(() -> {
            boolean ok = false;
            try {
                byte[] data = Native.serialize();
                if (data != null && data.length > 0) {
                    File target = stateFile(slot);
                    File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
                    try (FileOutputStream out = new FileOutputStream(tmp)) {
                        out.write(data); out.flush(); out.getFD().sync();
                    }
                    // Reemplazo atomico: si algo falla, el estado anterior queda intacto.
                    ok = tmp.renameTo(target);
                    if (!ok) tmp.delete();
                }
            } catch (Exception ignored) {}
            if (ok) prefs.edit().putInt("stat_states", prefs.getInt("stat_states", 0) + 1).apply();
            resumeAfterState(ok ? "Estado " + slot + " guardado" : "No se pudo guardar el estado");
        }).start();
    }
    void loadState(int slot) {
        File f = stateFile(slot);
        if (!f.exists()) { resumeAfterState("Estado " + slot + " vacío"); return; }
        new Thread(() -> {
            boolean ok = false;
            try {
                long len = f.length();
                if (len > 0 && len <= 64L * 1024 * 1024) {
                    byte[] data = new byte[(int) len];
                    int off = 0;
                    try (FileInputStream in = new FileInputStream(f)) {
                        int n;
                        while (off < data.length && (n = in.read(data, off, data.length - off)) > 0) off += n;
                    }
                    if (off == data.length) ok = Native.unserialize(data);
                }
            } catch (Exception ignored) {}
            resumeAfterState(ok ? "Estado " + slot + " cargado" : "No se pudo cargar el estado");
        }).start();
    }

    // ---------- captura / grabacion / compartir ----------
    Bitmap frameBitmap(int maxW, int maxH) {
        int[] px = Native.capturePixels();
        if (px == null || px.length < 3) return null;
        int w = px[0], h = px[1];
        if (w <= 0 || h <= 0 || px.length < 2 + w * h) return null;
        Bitmap bmp = Bitmap.createBitmap(px, 2, w, w, h, Bitmap.Config.ARGB_8888);
        if (w > maxW || h > maxH) {
            float r = Math.min((float) maxW / w, (float) maxH / h);
            Bitmap scaled = Bitmap.createScaledBitmap(bmp,
                Math.max(1, Math.round(w * r)), Math.max(1, Math.round(h * r)), true);
            if (scaled != bmp) bmp.recycle();
            return scaled;
        }
        return bmp;
    }
    File shareDir() { File d = new File(getCacheDir(), "share"); d.mkdirs(); return d; }
    String stamp() {
        return new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
            .format(new java.util.Date());
    }
    String safeName() { return gameName.replaceAll("[^A-Za-z0-9._-]", "_"); }
    // Guarda en galeria (Pictures/Movies > Orange N64) y deja copia para compartir.
    File saveMedia(byte[] data, String name, String mime, boolean video) {
        File share = new File(shareDir(), name);
        try (FileOutputStream out = new FileOutputStream(share)) { out.write(data); }
        catch (Exception e) { return null; }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    (video ? "Movies" : "Pictures") + "/Orange N64");
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                Uri uri = getContentResolver().insert(
                    video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                          : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                if (uri != null) {
                    boolean wrote = false;
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        if (out != null) { out.write(data); wrote = true; }
                    }
                    if (wrote) {
                        ContentValues done = new ContentValues();
                        done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                        getContentResolver().update(uri, done, null, null);
                    } else getContentResolver().delete(uri, null, null);
                }
            }
        } catch (Exception ignored) {}
        return share;
    }
    void shareFile(File f, String mime, String title) {
        if (f == null || !f.exists()) {
            Toast.makeText(this, "No hay archivo para compartir", Toast.LENGTH_SHORT).show();
            return;
        }
        Uri uri = Uri.parse("content://com.zakponeck.orangen64.files/" + Uri.encode(f.getName()));
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(mime);
        i.putExtra(Intent.EXTRA_STREAM, uri);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        menuPaused = false; applyPause();
        try { startActivity(Intent.createChooser(i, title)); }
        catch (Exception e) { Toast.makeText(this, "Ninguna app aceptó compartirlo", Toast.LENGTH_SHORT).show(); }
    }
    void capturePng(boolean share) {
        new Thread(() -> {
            Bitmap bmp = frameBitmap(960, 720);
            File saved = null;
            if (bmp != null) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                if (bmp.compress(Bitmap.CompressFormat.PNG, 100, bos))
                    saved = saveMedia(bos.toByteArray(),
                        "OrangeN64-" + safeName() + "-" + stamp() + ".png", "image/png", false);
                bmp.recycle();
            }
            final File savedF = saved;
            if (savedF != null) {
                lastCapture = savedF;
                prefs.edit().putInt("stat_shots", prefs.getInt("stat_shots", 0) + 1).apply();
            }
            runOnUiThread(() -> {
                if (savedF == null) {
                    menuPaused = false; applyPause();
                    Toast.makeText(this, "No se pudo capturar (¿ya cargó el juego?)", Toast.LENGTH_SHORT).show();
                } else if (share) {
                    shareFile(savedF, "image/png", "Compartir captura");
                } else {
                    menuPaused = false; applyPause();
                    Toast.makeText(this, "📸 Captura guardada en Pictures/Orange N64", Toast.LENGTH_SHORT).show();
                }
            });
        }).start();
    }
    void shareState(int slot) {
        File f = stateFile(slot);
        if (!f.exists()) { resumeAfterState("Estado " + slot + " vacío"); return; }
        File copy = new File(shareDir(), safeName() + "-estado" + slot + ".state");
        new Thread(() -> {
            boolean ok = false;
            try (InputStream in = new FileInputStream(f);
                 FileOutputStream out = new FileOutputStream(copy)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                ok = true;
            } catch (Exception ignored) {}
            final boolean okF = ok;
            runOnUiThread(() -> {
                if (okF) shareFile(copy, "application/octet-stream", "Compartir estado " + slot);
                else resumeAfterState("No se pudo preparar el estado");
            });
        }).start();
    }
    void startRecording(String kind) {
        if (recording) return;
        recording = true; recordKind = kind;
        menuPaused = false; applyPause();
        recLabel.setVisibility(View.VISIBLE);
        final boolean gif = kind.equals("gif");
        final int fps = gif ? 10 : 12;
        final int maxFrames = fps * 10;
        recordThread = new Thread(() -> {
            List<Bitmap> frames = new ArrayList<>();
            long start = System.currentTimeMillis();
            while (recording && frames.size() < maxFrames) {
                Bitmap bmp = frameBitmap(320, 240);
                if (bmp != null) {
                    if (bmp.getWidth() != 320 || bmp.getHeight() != 240) {
                        Bitmap sc = Bitmap.createScaledBitmap(bmp, 320, 240, true);
                        if (sc != bmp) bmp.recycle();
                        bmp = sc;
                    }
                    frames.add(bmp);
                    final int secs = (int) ((System.currentTimeMillis() - start) / 1000);
                    runOnUiThread(() -> recLabel.setText("● REC " + kind.toUpperCase(Locale.ROOT)
                        + " " + secs + "s · ☰ Menú → Grabar para parar"));
                }
                try { Thread.sleep(1000 / fps); } catch (InterruptedException ignored) {}
            }
            recording = false;
            File saved = null;
            try {
                if (frames.size() >= 2) {
                    if (gif) {
                        ByteArrayOutputStream bos = new ByteArrayOutputStream();
                        GifEncoder.encode(frames, 1000 / fps, bos);
                        saved = saveMedia(bos.toByteArray(),
                            "OrangeN64-" + safeName() + "-" + stamp() + ".gif", "image/gif", false);
                    } else {
                        File tmp = new File(shareDir(), "tmp-record.mp4");
                        if (Mp4Encoder.encode(frames, fps, tmp)) {
                            byte[] data = new byte[(int) tmp.length()];
                            try (InputStream in = new FileInputStream(tmp)) {
                                int off = 0, n;
                                while (off < data.length && (n = in.read(data, off, data.length - off)) > 0) off += n;
                            }
                            saved = saveMedia(data,
                                "OrangeN64-" + safeName() + "-" + stamp() + ".mp4", "video/mp4", true);
                        }
                    }
                }
            } catch (Exception ignored) {}
            for (Bitmap b : frames) b.recycle();
            final File savedF = saved;
            if (savedF != null) {
                lastCapture = savedF;
                String key = gif ? "stat_gifs" : "stat_mp4s";
                prefs.edit().putInt(key, prefs.getInt(key, 0) + 1).apply();
            }
            runOnUiThread(() -> {
                recLabel.setVisibility(View.GONE);
                Toast.makeText(this, savedF != null
                    ? (gif ? "🎞 GIF guardado en Pictures/Orange N64"
                           : "🎬 MP4 guardado en Movies/Orange N64")
                    : "Grabación demasiado corta o falló el codificador",
                    Toast.LENGTH_LONG).show();
            });
        });
        recordThread.start();
        Toast.makeText(this, "Grabando " + kind.toUpperCase(Locale.ROOT)
            + " (máx. 10 s). Para parar: ☰ Menú → Grabar " + kind.toUpperCase(Locale.ROOT),
            Toast.LENGTH_LONG).show();
    }
    void stopRecording() {
        recording = false;
        menuPaused = false; applyPause();
        Toast.makeText(this, "Terminando grabación…", Toast.LENGTH_SHORT).show();
    }

    // ---------- trucos GameShark ----------
    String cheatKey() { return "cheats_" + romFileName; }
    // Valida pares "AAAAAAAA VVVV" (8+4 hex), max. 16 pares. Devuelve normalizado o null.
    static String validateCheat(String code) {
        String[] tok = code.replace('+', ' ').replace(',', ' ').trim().split("\\s+");
        if (tok.length == 0 || tok.length % 2 != 0 || tok.length > 32) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < tok.length; i += 2) {
            if (!tok[i].matches("[0-9A-Fa-f]{8}") || !tok[i + 1].matches("[0-9A-Fa-f]{4}"))
                return null;
            if (sb.length() > 0) sb.append('+');
            sb.append(tok[i].toUpperCase(Locale.ROOT)).append(' ')
              .append(tok[i + 1].toUpperCase(Locale.ROOT));
        }
        return sb.toString();
    }
    // Lineas guardadas: "[!off ]Nombre :: codigo". Devuelve {nombre, codigoNormalizado, activo}
    List<String[]> cheatList() {
        List<String[]> out = new ArrayList<>();
        String text = prefs.getString(cheatKey(), "");
        for (String line : text.split("\n")) {
            line = line.trim();
            if (line.isEmpty()) continue;
            boolean on = !line.startsWith("!off ");
            if (!on) line = line.substring(5).trim();
            int sep = line.indexOf("::");
            String name = sep >= 0 ? line.substring(0, sep).trim() : "Truco";
            String code = sep >= 0 ? line.substring(sep + 2).trim() : line;
            String norm = validateCheat(code);
            if (norm != null && out.size() < 20)
                out.add(new String[]{name.isEmpty() ? "Truco" : name, norm, on ? "1" : "0"});
        }
        return out;
    }
    void saveCheats(List<String[]> list) {
        StringBuilder sb = new StringBuilder();
        for (String[] c : list) {
            if (sb.length() > 0) sb.append('\n');
            if (c[2].equals("0")) sb.append("!off ");
            sb.append(c[0]).append(" :: ").append(c[1]);
        }
        prefs.edit().putString(cheatKey(), sb.toString()).apply();
    }
    void applyCheats(boolean countStat) {
        List<String[]> list = cheatList();
        StringBuilder sb = new StringBuilder();
        int active = 0;
        for (String[] c : list) if (c[2].equals("1")) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(c[1]); active++;
        }
        boolean ok = Native.applyCheats(sb.toString());
        if (ok && countStat && active > 0)
            prefs.edit().putInt("stat_cheats", prefs.getInt("stat_cheats", 0) + active).apply();
    }
    void showCheats() {
        List<String[]> list = cheatList();
        if (list.isEmpty()) { editCheats(); return; }
        CharSequence[] items = new CharSequence[list.size()];
        boolean[] checked = new boolean[list.size()];
        for (int i = 0; i < list.size(); i++) {
            items[i] = list.get(i)[0] + "  (" + list.get(i)[1] + ")";
            checked[i] = list.get(i)[2].equals("1");
        }
        new AlertDialog.Builder(this).setTitle("✨ Trucos GameShark")
            .setMultiChoiceItems(items, checked, (d, w, isChecked) ->
                list.get(w)[2] = isChecked ? "1" : "0")
            .setPositiveButton("Aplicar", (d, w) -> {
                saveCheats(list); applyCheats(true);
                menuPaused = false; applyPause();
                Toast.makeText(this, "✨ Trucos aplicados", Toast.LENGTH_SHORT).show();
            })
            .setNeutralButton("Editar códigos", (d, w) -> editCheats())
            .setNegativeButton("Cerrar", (d, w) -> { menuPaused = false; applyPause(); })
            .setOnCancelListener(d -> { menuPaused = false; applyPause(); })
            .show();
    }
    void editCheats() {
        EditText input = new EditText(this);
        input.setHint("Nombre :: 80000000 0001\nUn truco por línea. Varios pares con +");
        input.setMinLines(4);
        StringBuilder cur = new StringBuilder();
        for (String[] c : cheatList()) {
            if (cur.length() > 0) cur.append('\n');
            cur.append(c[0]).append(" :: ").append(c[1]);
        }
        input.setText(cur.toString());
        new AlertDialog.Builder(this).setTitle("✨ Editar trucos GameShark")
            .setMessage("Formato por línea: Nombre :: AAAAAAAA VVVV (dirección de 8 hex y valor de 4 hex; varios pares separados con +). Máx. 20 trucos, 16 pares cada uno. Un código equivocado puede colgar el juego: guarda un estado antes.")
            .setView(input)
            .setPositiveButton("Guardar y aplicar", (d, w) -> {
                List<String[]> list = new ArrayList<>();
                int bad = 0;
                for (String line : input.getText().toString().split("\n")) {
                    line = line.trim();
                    if (line.isEmpty()) continue;
                    int sep = line.indexOf("::");
                    String name = sep >= 0 ? line.substring(0, sep).trim() : "Truco";
                    String code = sep >= 0 ? line.substring(sep + 2).trim() : line;
                    String norm = validateCheat(code);
                    if (norm == null || list.size() >= 20) { bad++; continue; }
                    list.add(new String[]{name.isEmpty() ? "Truco" : name, norm, "1"});
                }
                saveCheats(list); applyCheats(true);
                menuPaused = false; applyPause();
                Toast.makeText(this, "✨ " + list.size() + " truco(s) guardados y aplicados"
                    + (bad > 0 ? " · " + bad + " línea(s) rechazadas por formato" : ""),
                    Toast.LENGTH_LONG).show();
            })
            .setNegativeButton("Cancelar", (d, w) -> { menuPaused = false; applyPause(); })
            .setOnCancelListener(d -> { menuPaused = false; applyPause(); })
            .show();
    }

    // ---------- controles movibles / tamano por juego ----------
    void applyControlLayout() {
        for (Map.Entry<String, View> e : controlGroups.entrySet()) {
            View v = e.getValue();
            v.setTranslationX(prefs.getFloat("ctrl_" + romFileName + "_" + e.getKey() + "_x", 0f));
            v.setTranslationY(prefs.getFloat("ctrl_" + romFileName + "_" + e.getKey() + "_y", 0f));
            v.setScaleX(controlScale); v.setScaleY(controlScale);
        }
    }
    void setChildrenClickable(View v, boolean clickable) {
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) setChildrenClickable(g.getChildAt(i), clickable);
        }
        v.setClickable(clickable);
    }
    void editControls() {
        if (editingControls) { menuPaused = false; applyPause(); return; }
        editingControls = true;
        // el juego sigue en pausa (menuPaused) mientras se mueven
        for (Map.Entry<String, View> e : controlGroups.entrySet()) {
            View v = e.getValue();
            setChildrenClickable(v, false);
            v.setBackgroundColor(0x33FF7A00);
            final float[] start = new float[4];
            v.setOnTouchListener((view, ev) -> {
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    start[0] = ev.getRawX(); start[1] = ev.getRawY();
                    start[2] = view.getTranslationX(); start[3] = view.getTranslationY();
                } else if (ev.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    float nx = start[2] + ev.getRawX() - start[0];
                    float ny = start[3] + ev.getRawY() - start[1];
                    float lim = dp(420);
                    view.setTranslationX(Math.max(-lim, Math.min(lim, nx)));
                    view.setTranslationY(Math.max(-lim, Math.min(lim, ny)));
                }
                return true;
            });
        }
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        bar.setBackgroundColor(0xDD2A1507);
        bar.setPadding(dp(10), dp(8), dp(10), dp(8));
        TextView hint = new TextView(this);
        hint.setText("Arrastra cada grupo · Tamaño:");
        hint.setTextColor(0xFFFFF3E6);
        bar.addView(hint);
        Button minus = editBtn("−", v -> setControlScale(controlScale - 0.1f));
        Button plus = editBtn("+", v -> setControlScale(controlScale + 0.1f));
        Button reset = editBtn("Restablecer", v -> {
            controlScale = 1f;
            for (View g : controlGroups.values()) {
                g.setTranslationX(0); g.setTranslationY(0);
                g.setScaleX(1f); g.setScaleY(1f);
            }
        });
        Button done = editBtn("✔ Listo", v -> finishEditControls(bar));
        bar.addView(minus); bar.addView(plus); bar.addView(reset); bar.addView(done);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL; lp.setMargins(0, dp(56), 0, 0);
        editBar = bar;
        rootLayout.addView(bar, lp);
        Toast.makeText(this, "🎛 Arrastra stick, cruceta, A/B, C, L/Z/R o START/Menú. Se guarda para este juego.",
            Toast.LENGTH_LONG).show();
    }
    Button editBtn(String t, View.OnClickListener l) {
        Button b = new Button(this); b.setText(t); b.setAllCaps(false);
        b.setTextColor(0xFFFFF3E6); b.setBackground(pill(0xAA3A1D08));
        b.setOnClickListener(l);
        return b;
    }
    void setControlScale(float s) {
        controlScale = Math.max(0.6f, Math.min(1.4f, s));
        for (View g : controlGroups.values()) { g.setScaleX(controlScale); g.setScaleY(controlScale); }
    }
    void finishEditControls(View bar) {
        SharedPreferences.Editor ed = prefs.edit();
        ed.putFloat("ctrlscale_" + romFileName, controlScale);
        for (Map.Entry<String, View> e : controlGroups.entrySet()) {
            ed.putFloat("ctrl_" + romFileName + "_" + e.getKey() + "_x", e.getValue().getTranslationX());
            ed.putFloat("ctrl_" + romFileName + "_" + e.getKey() + "_y", e.getValue().getTranslationY());
            e.getValue().setOnTouchListener(null);
            e.getValue().setBackgroundColor(0);
            setChildrenClickable(e.getValue(), true);
        }
        ed.apply(); applyHidden();
        rootLayout.removeView(bar); editBar = null;
        editingControls = false;
        menuPaused = false; applyPause();
        Toast.makeText(this, "🎛 Controles guardados para " + gameName, Toast.LENGTH_SHORT).show();
    }

    @Override public void onBackPressed() {
        if (editingControls && editBar != null) { finishEditControls(editBar); return; }
        menu();
    }
}
