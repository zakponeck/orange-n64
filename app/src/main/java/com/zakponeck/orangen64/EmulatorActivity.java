package com.zakponeck.orangen64;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.*;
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

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        romPath = getIntent().getStringExtra("rom");
        gameName = getIntent().getStringExtra("name");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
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
        setContentView(root);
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
        int res = getSharedPreferences("orange-n64", MODE_PRIVATE).getInt("res", 1);
        if (res < 0 || res > 2) res = 1;
        int w = res == 0 ? 320 : res == 2 ? 960 : 640;
        int hh = res == 0 ? 240 : res == 2 ? 720 : 480;
        boolean ok = Native.start(h.getSurface(), core.getAbsolutePath(), romPath,
            sys.getAbsolutePath(), save.getAbsolutePath(), w, hh);
        if (!ok) { status.setText("No se pudo iniciar el núcleo."); return; }
        applyPause();
        startAudio();
        new Thread(() -> {
            for (int i = 0; i < 300; i++) {
                int s = Native.status();
                if (s == 1) { runOnUiThread(() -> status.setVisibility(View.GONE)); return; }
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
    @Override protected void onDestroy() { stopAll(); super.onDestroy(); }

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
        // L / R / Z arriba
        LinearLayout shoulders = new LinearLayout(this);
        shoulders.addView(btn("L", Native.SELECT, 64));
        shoulders.addView(btn("Z", Native.L2, 64));
        shoulders.addView(btn("R", Native.R2, 64));
        FrameLayout.LayoutParams shLp = new FrameLayout.LayoutParams(-2, -2);
        shLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL; shLp.setMargins(0, dp(10), 0, 0);
        c.addView(shoulders, shLp);
        // A / B derecha abajo
        FrameLayout ab = new FrameLayout(this);
        View aBtn = btn("A", Native.B, 84); aBtn.setBackground(circle(0xCC1E6FD9));
        View bBtn = btn("B", Native.Y, 72); bBtn.setBackground(circle(0xCC2E9E4F));
        FrameLayout.LayoutParams aLp = new FrameLayout.LayoutParams(dp(84), dp(84));
        aLp.gravity = Gravity.BOTTOM | Gravity.RIGHT; aLp.setMargins(0, 0, dp(26), dp(30));
        FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(dp(72), dp(72));
        bLp.gravity = Gravity.BOTTOM | Gravity.RIGHT; bLp.setMargins(0, 0, dp(118), dp(96));
        ab.addView(bBtn, bLp); ab.addView(aBtn, aLp);
        c.addView(ab, new FrameLayout.LayoutParams(-1, -1));
        // botones C amarillos en rombo, encima de A/B
        FrameLayout cbox = new FrameLayout(this);
        addC(cbox, "C▲", Native.X, 44, 0);
        addC(cbox, "C▼", Native.A, 44, 88);
        addC(cbox, "C◀", Native.L, 0, 44);
        addC(cbox, "C▶", Native.R, 88, 44);
        FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(dp(132), dp(132));
        cLp.gravity = Gravity.BOTTOM | Gravity.RIGHT; cLp.setMargins(0, 0, dp(30), dp(150));
        c.addView(cbox, cLp);
        // Start + menu
        LinearLayout bottom = new LinearLayout(this);
        bottom.addView(btn("START", Native.START, 76));
        Button menu = new Button(this); menu.setText("☰ Menú"); menu.setTextColor(0xFFFFF3E6);
        menu.setBackground(pill(0xAA2A1507)); menu.setOnClickListener(v -> menu());
        bottom.addView(menu);
        FrameLayout.LayoutParams btLp = new FrameLayout.LayoutParams(-2, -2);
        btLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL; btLp.setMargins(0, 0, 0, dp(14));
        c.addView(bottom, btLp);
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
                return true;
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
            if (action == MotionEvent.ACTION_DOWN && activePointer < 0) {
                activePointer = e.getPointerId(0);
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
        if (menuPaused) return;
        menuPaused = true; applyPause();
        new AlertDialog.Builder(this).setTitle("🍊 " + gameName)
            .setItems(new CharSequence[]{
                "↺ Reiniciar juego", "💾 Guardar estado", "📂 Cargar estado",
                "▶ Seguir jugando", "🚪 Salir"}, (d, w) -> {
                if (w == 0) confirmRestart();
                else if (w == 1) stateSlots(true);
                else if (w == 2) stateSlots(false);
                else if (w == 3) { menuPaused = false; applyPause(); }
                else finish();
            })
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
    void stateSlots(boolean save) {
        CharSequence[] items = new CharSequence[10];
        for (int i = 0; i < 10; i++) {
            File f = stateFile(i + 1);
            items[i] = "Estado " + (i + 1) + (f.exists()
                ? " · " + java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(f.lastModified()))
                : " · vacío");
        }
        new AlertDialog.Builder(this).setTitle(save ? "💾 Guardar estado" : "📂 Cargar estado")
            .setItems(items, (d, w) -> {
                // El juego sigue en pausa mientras se guarda/carga; se reanuda al terminar.
                if (save) saveState(w + 1); else loadState(w + 1);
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
    @Override public void onBackPressed() { menu(); }
}
