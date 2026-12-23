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

public class EmulatorActivity extends Activity implements SurfaceHolder.Callback {
    String romPath, gameName;
    SurfaceView surfaceView;
    boolean started = false, audioRun = false;
    Thread audioThread;
    TextView status;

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

    public void surfaceCreated(SurfaceHolder h) {
        if (started) return;
        started = true;
        File core = new File(getApplicationInfo().nativeLibraryDir, "libmupen64plus.so");
        File sys = new File(getFilesDir(), "system"); sys.mkdirs();
        File save = new File(getFilesDir(), "saves"); save.mkdirs();
        int res = getSharedPreferences("orange-n64", MODE_PRIVATE).getInt("res", 1);
        int w = res == 0 ? 320 : res == 2 ? 960 : 640;
        int hh = res == 0 ? 240 : res == 2 ? 720 : 480;
        boolean ok = Native.start(h.getSurface(), core.getAbsolutePath(), romPath,
            sys.getAbsolutePath(), save.getAbsolutePath(), w, hh);
        if (!ok) { status.setText("No se pudo iniciar el núcleo."); return; }
        startAudio();
        new Thread(() -> {
            for (int i = 0; i < 300; i++) {
                int s = Native.status();
                if (s == 1) { runOnUiThread(() -> status.setVisibility(View.GONE)); return; }
                if (s == -1) {
                    runOnUiThread(() -> status.setText("El juego no cargó. Revisa que sea un archivo .z64/.n64/.v64 válido."));
                    return;
                }
                try { Thread.sleep(100); } catch (InterruptedException ignored) {}
            }
        }).start();
    }
    public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) {}
    public void surfaceDestroyed(SurfaceHolder h) { stopAll(); }

    void startAudio() {
        audioRun = true;
        audioThread = new Thread(() -> {
            int rate = 44100;
            for (int i = 0; i < 50 && Native.status() == 0; i++)
                try { Thread.sleep(100); } catch (InterruptedException ignored) {}
            if (Native.sampleRate() > 8000) rate = Native.sampleRate();
            int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, rate,
                AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT,
                Math.max(min, 16384), AudioTrack.MODE_STREAM);
            track.play();
            short[] buf = new short[4096];
            while (audioRun) {
                int n = Native.drainAudio(buf);
                if (n > 0) track.write(buf, 0, n);
                else try { Thread.sleep(8); } catch (InterruptedException ignored) {}
            }
            track.stop(); track.release();
        });
        audioThread.start();
    }
    void stopAll() {
        if (!started) return;
        started = false; audioRun = false;
        Native.stop();
    }
    @Override protected void onPause() { super.onPause(); if (started) Native.setPaused(true); }
    @Override protected void onResume() { super.onResume(); if (started) Native.setPaused(false); hideBars(); }
    @Override protected void onDestroy() { stopAll(); super.onDestroy(); }

    // ---------- controles ----------
    View controls() {
        FrameLayout c = new FrameLayout(this);
        // stick analogico izquierda
        StickView stick = new StickView(this);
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
        b.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) { Native.setButton(id, true); v.setAlpha(0.65f); }
            else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                Native.setButton(id, false); v.setAlpha(1f);
            }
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
        float cx, cy, kx, ky; boolean active = false;
        StickView(Context ctx) { super(ctx); }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            cx = w / 2f; cy = h / 2f; if (!active) { kx = cx; ky = cy; }
        }
        @Override protected void onDraw(Canvas canvas) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0x663A1D08); canvas.drawCircle(cx, cy, cx - dp(4), p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2)); p.setColor(0x66FFB25E);
            canvas.drawCircle(cx, cy, cx - dp(4), p);
            p.setStyle(Paint.Style.FILL); p.setColor(0xCCFF7A00);
            canvas.drawCircle(kx, ky, dp(30), p);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            float r = cx - dp(34);
            if (e.getAction() == MotionEvent.ACTION_DOWN || e.getAction() == MotionEvent.ACTION_MOVE) {
                float dx = e.getX() - cx, dy = e.getY() - cy;
                float len = (float) Math.hypot(dx, dy);
                if (len > r) { dx *= r / len; dy *= r / len; }
                kx = cx + dx; ky = cy + dy; active = true;
                Native.setAnalog((int) (dx / r * 32767), (int) (dy / r * 32767));
            } else {
                kx = cx; ky = cy; active = false; Native.setAnalog(0, 0);
            }
            invalidate(); return true;
        }
    }

    // ---------- menu ----------
    void menu() {
        Native.setPaused(true);
        new AlertDialog.Builder(this).setTitle("🍊 " + gameName)
            .setItems(new CharSequence[]{
                "↺ Reiniciar juego", "💾 Guardar estado", "📂 Cargar estado",
                "▶ Seguir jugando", "🚪 Salir"}, (d, w) -> {
                if (w == 0) confirmRestart();
                else if (w == 1) stateSlots(true);
                else if (w == 2) stateSlots(false);
                else if (w == 3) Native.setPaused(false);
                else finish();
            })
            .setOnCancelListener(d -> Native.setPaused(false))
            .show();
    }
    void confirmRestart() {
        new AlertDialog.Builder(this).setTitle("↺ Reiniciar juego")
            .setMessage("El juego vuelve a arrancar. Se conserva tu partida guardada y tus estados; el progreso no guardado se pierde.")
            .setPositiveButton("Reiniciar", (d, w) -> { Native.reset(); Native.setPaused(false); })
            .setNegativeButton("Cancelar", (d, w) -> Native.setPaused(false))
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
                Native.setPaused(false);
                if (save) saveState(w + 1); else loadState(w + 1);
            })
            .setOnCancelListener(d -> Native.setPaused(false))
            .show();
    }
    void saveState(int slot) {
        new Thread(() -> {
            byte[] data = Native.serialize();
            boolean ok = false;
            if (data != null) {
                try (FileOutputStream out = new FileOutputStream(stateFile(slot))) {
                    out.write(data); ok = true;
                } catch (IOException ignored) {}
            }
            final boolean okF = ok;
            runOnUiThread(() -> Toast.makeText(this,
                okF ? "Estado " + slot + " guardado" : "No se pudo guardar el estado", Toast.LENGTH_SHORT).show());
        }).start();
    }
    void loadState(int slot) {
        File f = stateFile(slot);
        if (!f.exists()) { Toast.makeText(this, "Estado " + slot + " vacío", Toast.LENGTH_SHORT).show(); return; }
        new Thread(() -> {
            boolean ok = false;
            try {
                byte[] data = new byte[(int) f.length()];
                try (FileInputStream in = new FileInputStream(f)) {
                    int off = 0, n;
                    while (off < data.length && (n = in.read(data, off, data.length - off)) > 0) off += n;
                }
                ok = Native.unserialize(data);
            } catch (IOException ignored) {}
            final boolean okF = ok;
            runOnUiThread(() -> Toast.makeText(this,
                okF ? "Estado " + slot + " cargado" : "No se pudo cargar el estado", Toast.LENGTH_SHORT).show());
        }).start();
    }
    @Override public void onBackPressed() { menu(); }
}
