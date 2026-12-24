package com.zakponeck.orangen64;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

public class MainActivity extends Activity {
    static final int ORANGE = 0xFFFF7A00, DARK = 0xFF160B04, CARD = 0xFF2A1507, TEXT = 0xFFFFF3E6, MUTED = 0xFFD8C3B0;
    LinearLayout listBox;
    EditText search;
    String filter = "todos";
    SharedPreferences prefs;
    final List<Button> sideButtons = new ArrayList<>();
    final List<String[]> sideLabels = new ArrayList<>();

    File gamesDir() { File d = new File(getFilesDir(), "games"); d.mkdirs(); return d; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("orange-n64", MODE_PRIVATE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(DARK);
        root.addView(sidebar());
        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setPadding(dp(18), dp(16), dp(18), dp(16));
        TextView title = tv("🍊 Orange N64", 30, TEXT, true);
        TextView sub = tv("Nintendo 64 · núcleo Mupen64Plus · tus juegos, sin ROMs incluidos", 14, MUTED, false);
        search = new EditText(this);
        search.setHint("Buscar juego…"); search.setTextColor(TEXT); search.setHintTextColor(MUTED);
        search.setBackground(round(0xFF241106, 14)); search.setPadding(dp(14), dp(10), dp(14), dp(10));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            public void onTextChanged(CharSequence s, int a, int c, int d) { refresh(); }
            public void afterTextChanged(Editable s) {}
        });
        ScrollView scroll = new ScrollView(this);
        listBox = new LinearLayout(this); listBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listBox);
        main.addView(title); main.addView(sub);
        main.addView(search, lp(-1, -2, 0, 14, 0, 12));
        main.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(main, new LinearLayout.LayoutParams(0, -1, 1f));
        setContentView(root);
        refresh();
    }
    @Override protected void onResume() { super.onResume(); if (listBox != null) refresh(); }

    View sidebar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(0xFF1E0E04);
        bar.setPadding(dp(10), dp(16), dp(10), dp(16));
        // En vertical la barra se queda en iconos para no robar ancho a la lista.
        bar.addView(tv("🍊", 30, TEXT, true));
        bar.addView(sideBtn("🎮", "🎮 Juegos", v -> { filter = "todos"; refresh(); }));
        bar.addView(sideBtn("⭐", "⭐ Favoritos", v -> { filter = "fav"; refresh(); }));
        bar.addView(sideBtn("🕘", "🕘 Recientes", v -> { filter = "rec"; refresh(); }));
        bar.addView(sideBtn("➕", "➕ Importar", v -> pickGames()));
        bar.addView(sideBtn("⚙️", "⚙️ Ajustes", v -> settings()));
        bar.addView(sideBtn("ℹ️", "ℹ️ Créditos", v -> credits()));
        applySidebarLabels();
        return bar;
    }
    Button sideBtn(String icon, String full, View.OnClickListener l) {
        Button b = new Button(this); b.setTextColor(TEXT); b.setAllCaps(false);
        b.setBackground(round(0xFF2A1507, 12)); b.setOnClickListener(l);
        b.setLayoutParams(lp(-1, -2, 0, 10, 0, 0));
        sideButtons.add(b); sideLabels.add(new String[]{icon, full});
        return b;
    }
    void applySidebarLabels() {
        boolean portrait = getResources().getConfiguration().orientation
            == android.content.res.Configuration.ORIENTATION_PORTRAIT;
        for (int i = 0; i < sideButtons.size(); i++)
            sideButtons.get(i).setText(sideLabels.get(i)[portrait ? 0 : 1]);
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        applySidebarLabels(); refresh();
    }

    void refresh() {
        if (listBox == null) return;
        listBox.removeAllViews();
        File[] files = gamesDir().listFiles();
        List<File> games = new ArrayList<>();
        if (files != null) for (File f : files) if (isRom(f.getName())) games.add(f);
        String q = search == null ? "" : search.getText().toString().toLowerCase(Locale.ROOT).trim();
        Set<String> favs = prefs.getStringSet("favs", new HashSet<>());
        games.removeIf(f -> !q.isEmpty() && !pretty(f).toLowerCase(Locale.ROOT).contains(q));
        if (filter.equals("fav")) games.removeIf(f -> !favs.contains(f.getName()));
        if (filter.equals("rec")) games.removeIf(f -> prefs.getLong("played_" + f.getName(), 0) == 0);
        games.sort((a, b2) -> filter.equals("rec")
            ? Long.compare(prefs.getLong("played_" + b2.getName(), 0), prefs.getLong("played_" + a.getName(), 0))
            : pretty(a).compareToIgnoreCase(pretty(b2)));
        String last = prefs.getString("last", null);
        if (last != null && filter.equals("todos") && q.isEmpty()) {
            File lf = new File(gamesDir(), last);
            if (lf.exists()) listBox.addView(card(lf, true));
        }
        if (games.isEmpty()) {
            TextView empty = tv("Todavía no hay juegos.\n\nToca ➕ Importar y elige tus archivos .z64, .n64 o .v64.\nOrange N64 no incluye juegos: cada quien importa los suyos.", 16, MUTED, false);
            empty.setPadding(dp(16), dp(24), dp(16), dp(16));
            listBox.addView(empty);
        }
        for (File f : games) listBox.addView(card(f, false));
    }

    View card(File f, boolean cont) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setBackground(round(CARD, 18));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setLayoutParams(lp(-1, -2, 0, 0, 0, 12));
        c.setGravity(Gravity.CENTER_VERTICAL);
        TextView icon = tv(cont ? "▶️" : "🎴", 30, TEXT, true);
        LinearLayout texts = new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(tv((cont ? "Continuar · " : "") + pretty(f), 18, TEXT, true));
        texts.addView(tv(String.format(Locale.US, "%.1f MB · %s", f.length() / 1048576.0,
            f.getName().substring(f.getName().lastIndexOf('.') + 1).toUpperCase(Locale.ROOT)), 13, MUTED, false));
        boolean fav = prefs.getStringSet("favs", new HashSet<>()).contains(f.getName());
        Button star = new Button(this); star.setText(fav ? "⭐" : "☆"); star.setBackgroundColor(0);
        star.setOnClickListener(v -> {
            Set<String> s = new HashSet<>(prefs.getStringSet("favs", new HashSet<>()));
            if (!s.remove(f.getName())) s.add(f.getName());
            prefs.edit().putStringSet("favs", s).apply(); refresh();
        });
        c.addView(icon);
        c.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        c.addView(star);
        c.setOnClickListener(v -> play(f));
        c.setOnLongClickListener(v -> { gameOptions(f); return true; });
        return c;
    }

    void gameOptions(File f) {
        new AlertDialog.Builder(this).setTitle(pretty(f))
            .setItems(new CharSequence[]{"▶ Jugar", "🗑 Eliminar de la biblioteca"}, (d, w) -> {
                if (w == 0) play(f);
                else new AlertDialog.Builder(this).setTitle("¿Eliminar?")
                    .setMessage("Se borra la copia importada de " + pretty(f) + ". Tus estados se conservan.")
                    .setPositiveButton("Eliminar", (d2, w2) -> {
                        boolean gone = f.delete();
                        if (gone) {
                            SharedPreferences.Editor e = prefs.edit();
                            if (f.getName().equals(prefs.getString("last", null))) e.remove("last");
                            e.remove("played_" + f.getName());
                            Set<String> favs = new HashSet<>(prefs.getStringSet("favs", new HashSet<>()));
                            if (favs.remove(f.getName())) e.putStringSet("favs", favs);
                            e.apply();
                        }
                        Toast.makeText(this, gone ? "Eliminado de la biblioteca" : "No se pudo eliminar",
                            Toast.LENGTH_SHORT).show();
                        refresh();
                    })
                    .setNegativeButton("Cancelar", null).show();
            }).show();
    }

    void play(File f) {
        prefs.edit().putString("last", f.getName())
            .putLong("played_" + f.getName(), System.currentTimeMillis()).apply();
        Intent i = new Intent(this, EmulatorActivity.class);
        i.putExtra("rom", f.getAbsolutePath());
        i.putExtra("name", pretty(f));
        startActivity(i);
    }

    void pickGames() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType("*/*"); i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(i, 7);
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != 7 || res != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null)
            for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        new Thread(() -> {
            int ok = 0, bad = 0;
            for (Uri u : uris) {
                String name = displayName(u);
                if (name == null || !isImportable(name)) { bad++; continue; }
                // Solo el nombre base: un proveedor no puede escribir fuera de la biblioteca.
                name = new File(name).getName().replaceAll("[\\/:*?\"<>|]", "_");
                if (!isImportable(name)) { bad++; continue; }
                File target = uniqueFile(name);
                File tmp = new File(gamesDir(), ".import-" + System.nanoTime() + ".tmp");
                boolean done = false;
                try (InputStream in = getContentResolver().openInputStream(u);
                     FileOutputStream out = new FileOutputStream(tmp)) {
                    if (in == null) throw new IOException("sin flujo");
                    byte[] buf = new byte[65536]; int n; long total = 0;
                    byte[] head = new byte[4]; int headLen = 0;
                    while ((n = in.read(buf)) > 0) {
                        if (headLen < 4) {
                            int take = Math.min(4 - headLen, n);
                            System.arraycopy(buf, 0, head, headLen, take); headLen += take;
                        }
                        total += n;
                        if (total > MAX_ROM_BYTES) throw new IOException("demasiado grande");
                        out.write(buf, 0, n);
                    }
                    out.flush(); out.getFD().sync();
                    if (total <= 0 || !isN64Header(head)) throw new IOException("no es N64");
                    done = tmp.renameTo(target);
                } catch (Exception e) {
                    done = false;
                } finally {
                    if (!done) tmp.delete();
                }
                if (done) ok++; else bad++;
            }
            final int okF = ok, badF = bad;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, "Importados: " + okF + (badF > 0
                    ? " · rechazados: " + badF + " (solo .z64/.n64/.v64 válidos, máx. 128 MB)" : ""),
                    Toast.LENGTH_LONG).show();
                refresh();
            });
        }).start();
    }
    static final long MAX_ROM_BYTES = 128L * 1024 * 1024;
    // Nunca se sobrescribe un juego ya importado: se crea "nombre (2).z64", etc.
    File uniqueFile(String name) {
        File f = new File(gamesDir(), name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; ; i++) {
            f = new File(gamesDir(), base + " (" + i + ")" + ext);
            if (!f.exists()) return f;
        }
    }
    // Cabeceras reales N64: .z64 80 37 12 40, .v64 37 80 40 12, .n64 40 12 37 80.
    static boolean isN64Header(byte[] h) {
        if (h.length < 4) return false;
        int a = h[0] & 0xFF, b = h[1] & 0xFF, c = h[2] & 0xFF, d = h[3] & 0xFF;
        return (a == 0x80 && b == 0x37 && c == 0x12 && d == 0x40)
            || (a == 0x37 && b == 0x80 && c == 0x40 && d == 0x12)
            || (a == 0x40 && b == 0x12 && c == 0x37 && d == 0x80);
    }
    String displayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) return c.getString(i);
            }
        } catch (Exception ignored) {}
        return null;
    }
    static boolean isRom(String n) {
        String s = n.toLowerCase(Locale.ROOT);
        return s.endsWith(".z64") || s.endsWith(".n64") || s.endsWith(".v64") || s.endsWith(".bin");
    }
    static boolean isImportable(String n) {
        String s = n.toLowerCase(Locale.ROOT);
        return s.endsWith(".z64") || s.endsWith(".n64") || s.endsWith(".v64");
    }
    static String pretty(File f) {
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        return (dot > 0 ? n.substring(0, dot) : n).replace('_', ' ');
    }

    void settings() {
        String[] opts = {"320x240 · más ligero", "640x480 · recomendado", "960x720 · más nítido"};
        int cur = prefs.getInt("res", 1);
        if (cur < 0 || cur > 2) cur = 1;
        new AlertDialog.Builder(this).setTitle("⚙️ Resolución interna")
            .setSingleChoiceItems(opts, cur, (d, w) -> {
                prefs.edit().putInt("res", w).apply(); d.dismiss();
                Toast.makeText(this, "Resolución: " + opts[w] + " (se aplica al abrir el juego)",
                    Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("Cerrar", null).show();
    }
    void credits() {
        new AlertDialog.Builder(this).setTitle("🍊 Orange N64")
            .setMessage("Hecho por zakponeck\nvargvikernes05@gmail.com\n\n"
                + "Núcleo de emulación: Mupen64Plus (versión libretro mupen64plus-next) con GLideN64, "
                + "licencia GPL-2.0 o posterior. El texto completo va en la app y en el repositorio.\n\n"
                + "Sin juegos ni BIOS incluidos: importa tus propios archivos .z64/.n64/.v64.\n"
                + "Proyecto sin afiliación con Nintendo.")
            .setPositiveButton("Cerrar", null).show();
    }

    TextView tv(String t, int sp, int color, boolean bold) {
        TextView v = new TextView(this); v.setText(t); v.setTextSize(sp); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }
    GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius));
        return g;
    }
    LinearLayout.LayoutParams lp(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(dp(l), dp(t), dp(r), dp(b)); return p;
    }
    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
}
