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
import java.net.*;
import java.util.*;
import java.util.zip.*;

public class MainActivity extends Activity {
    // Temas: nombre, fondo, tarjeta, texto, atenuado, barra, buscador
    static final Object[][] THEMES = {
        {"🍊 Naranja oscuro", 0xFF160B04, 0xFF2A1507, 0xFFFFF3E6, 0xFFD8C3B0, 0xFF1E0E04, 0xFF241106},
        {"🌌 Medianoche", 0xFF070B1A, 0xFF131C38, 0xFFEAF0FF, 0xFFA9B8DC, 0xFF0B1226, 0xFF101A33},
        {"🌲 Bosque", 0xFF07150C, 0xFF12291A, 0xFFEFFFF2, 0xFFAACDB4, 0xFF0B1E11, 0xFF102416},
        {"🍦 Crema claro", 0xFFFFF4E4, 0xFFFFFFFF, 0xFF3A2008, 0xFF8A6A4A, 0xFFFFE3C2, 0xFFFFFFFF},
    };
    static int ORANGE = 0xFFFF7A00, DARK, CARD, TEXT, MUTED, SIDEBAR, SEARCHBG;
    LinearLayout listBox;
    EditText search;
    String filter = "todos";
    SharedPreferences prefs;
    final List<Button> sideButtons = new ArrayList<>();
    final List<String[]> sideLabels = new ArrayList<>();
    // Caché de portadas acotada (48): sin límite, cada portada cambiada dejaba
    // la versión vieja en memoria para siempre.
    final Map<String, Bitmap> coverCache = new LinkedHashMap<String, Bitmap>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) { return size() > 48; }
    };
    final Handler searchHandler = new Handler(Looper.getMainLooper());
    final Runnable searchRefresh = this::refresh;
    File pendingCoverGame;
    static final int REQ_GAMES = 7, REQ_COVER = 8, REQ_EXPORT = 9, REQ_IMPORT = 10, REQ_REF = 11;
    long lastActionMs = 0;
    boolean gate() { long now = System.currentTimeMillis(); if (now - lastActionMs < 700) return false; lastActionMs = now; return true; }

    File gamesDir() { File d = new File(getFilesDir(), "games"); d.mkdirs(); return d; }
    File coversDir() { File d = new File(getFilesDir(), "covers"); d.mkdirs(); return d; }
    File coverFile(File f) { return new File(coversDir(), f.getName() + ".png"); }
    // Juegos sin copiar: la biblioteca guarda solo nombre + permiso SAF (y
    // entrada si es ZIP). Al jugar se copia/extrae SOLO ese juego a cache
    // temporal y se borra al volver; nunca queda duplicado en datos.
    Map<String, String[]> refMap() {
        Map<String, String[]> out = new LinkedHashMap<>();
        for (String rec : prefs.getStringSet("ext_games", new HashSet<>())) {
            String[] parts = rec.split("\n", 3);
            if (parts.length >= 2) out.put(parts[0], new String[]{parts[1], parts.length > 2 ? parts[2] : "0"});
        }
        return out;
    }
    boolean isRef(File f) { return refMap().containsKey(f.getName()) && !new File(gamesDir(), f.getName()).exists(); }
    long refSize(File f) { String[] r = refMap().get(f.getName()); try { return r == null ? 0 : Long.parseLong(r[1]); } catch (Exception e) { return 0; } }
    boolean refIsZip(File f) { String[] r = refMap().get(f.getName()); return r != null && r[0].contains("|ZIP|"); }
    void saveRef(String name, String uri, long size) {
        Set<String> set = new HashSet<>(prefs.getStringSet("ext_games", new HashSet<>()));
        set.removeIf(r -> r.split("\n", 3).length > 1 && r.split("\n", 3)[1].equals(uri));
        set.add(name.replace("\n", " ") + "\n" + uri + "\n" + size);
        prefs.edit().putStringSet("ext_games", set).apply();
    }
    void removeRef(File f) {
        Set<String> set = new HashSet<>(prefs.getStringSet("ext_games", new HashSet<>()));
        set.removeIf(r -> r.split("\n", 3)[0].equals(f.getName()));
        prefs.edit().putStringSet("ext_games", set).apply();
    }
    List<File> allGameFiles() {
        List<File> out = new ArrayList<>();
        File[] files = gamesDir().listFiles();
        if (files != null) for (File f : files) if (isRom(f.getName())) out.add(f);
        for (String name : refMap().keySet())
            if (isRom(name) && !new File(gamesDir(), name).exists()) out.add(new File(name));
        return out;
    }
    static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) { File[] fs = f.listFiles(); if (fs != null) for (File c : fs) deleteTree(c); }
        f.delete();
    }
    static long dirSize(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long t = 0; File[] fs = f.listFiles(); if (fs != null) for (File c : fs) t += dirSize(c);
        return t;
    }

    void applyTheme() {
        int t = prefs.getInt("theme", 0);
        if (t < 0 || t >= THEMES.length) t = 0;
        DARK = (Integer) THEMES[t][1]; CARD = (Integer) THEMES[t][2];
        TEXT = (Integer) THEMES[t][3]; MUTED = (Integer) THEMES[t][4];
        SIDEBAR = (Integer) THEMES[t][5]; SEARCHBG = (Integer) THEMES[t][6];
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("orange-n64", MODE_PRIVATE);
        applyTheme();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(DARK);
        ScrollView sideScroll = new ScrollView(this); sideScroll.addView(sidebar()); root.addView(sideScroll);
        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setPadding(dp(18), dp(16), dp(18), dp(16));
        TextView title = tv("🍊 Orange N64", 30, TEXT, true);
        TextView sub = tv("Nintendo 64 · núcleo Mupen64Plus · tus juegos, sin ROMs incluidos", 14, MUTED, false);
        search = new EditText(this);
        search.setHint("Buscar juego, colección o etiqueta…"); search.setTextColor(TEXT); search.setHintTextColor(MUTED);
        search.setBackground(round(SEARCHBG, 14)); search.setPadding(dp(14), dp(10), dp(14), dp(10));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            // Con espera: reconstruir toda la lista en cada tecla trababa la
            // búsqueda con bibliotecas grandes.
            public void onTextChanged(CharSequence s, int a, int c, int d) {
                searchHandler.removeCallbacks(searchRefresh);
                searchHandler.postDelayed(searchRefresh, 220);
            }
            public void afterTextChanged(Editable s) {}
        });
        ScrollView scroll = new ScrollView(this);
        listBox = new LinearLayout(this); listBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listBox);
        main.addView(title); main.addView(sub);
        main.addView(search, lp(-1, -2, 0, 14, 0, 12));
        main.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(main, new LinearLayout.LayoutParams(0, -1, 1f));
        root.setOnApplyWindowInsetsListener((v, in) -> { v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom()); return in; });
        setContentView(root);
        refresh();
    }
    @Override protected void onResume() {
        super.onResume();
        // Borrar la copia temporal del juego sin copiar puede pesar decenas
        // de MB: fuera del hilo principal para no trabar al volver.
        File tmp = new File(getCacheDir(), "refgame");
        new Thread(() -> deleteTree(tmp)).start();
        if (listBox != null) refresh();
    }
    @Override protected void onDestroy() { searchHandler.removeCallbacks(searchRefresh); super.onDestroy(); }
    // Búsqueda sin acentos: "pokemon" encuentra "Pokémon" y al revés.
    static String fold(String s) {
        return java.text.Normalizer.normalize(s.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD)
            .replaceAll("\\p{M}", "");
    }

    View sidebar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(SIDEBAR);
        bar.setPadding(dp(10), dp(16), dp(10), dp(16));
        bar.addView(tv("🍊", 30, TEXT, true));
        bar.addView(sideBtn("🎮", "🎮 Juegos", v -> { filter = "todos"; refresh(); }));
        bar.addView(sideBtn("⭐", "⭐ Favoritos", v -> { filter = "fav"; refresh(); }));
        bar.addView(sideBtn("🕘", "🕘 Recientes", v -> { filter = "rec"; refresh(); }));
        bar.addView(sideBtn("🏷️", "🏷️ Colecciones", v -> collections()));
        bar.addView(sideBtn("📊", "📊 Estadísticas", v -> stats()));
        bar.addView(sideBtn("➕", "➕ Importar", v -> pickGames()));
        bar.addView(sideBtn("⚙️", "⚙️ Ajustes", v -> settings()));
        bar.addView(sideBtn("ℹ️", "ℹ️ Créditos", v -> credits()));
        applySidebarLabels();
        return bar;
    }
    Button sideBtn(String icon, String full, View.OnClickListener l) {
        Button b = new Button(this); b.setTextColor(TEXT); b.setAllCaps(false);
        b.setBackground(round(CARD, 12)); b.setOnClickListener(l);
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

    String colOf(File f) { return prefs.getString("col_" + f.getName(), ""); }
    String tagsOf(File f) { return prefs.getString("tags_" + f.getName(), ""); }

    void refresh() {
        if (listBox == null) return;
        listBox.removeAllViews();
        List<File> games = allGameFiles();
        String q = search == null ? "" : fold(search.getText().toString().trim());
        Set<String> favs = prefs.getStringSet("favs", new HashSet<>());
        games.removeIf(f -> !q.isEmpty()
            && !fold(pretty(f) + " " + colOf(f) + " " + tagsOf(f)).contains(q));
        if (filter.equals("fav")) games.removeIf(f -> !favs.contains(f.getName()));
        if (filter.equals("rec")) games.removeIf(f -> prefs.getLong("played_" + f.getName(), 0) == 0);
        if (filter.startsWith("col:")) {
            String c = filter.substring(4);
            games.removeIf(f -> !colOf(f).equalsIgnoreCase(c));
        }
        games.sort((a, b2) -> filter.equals("rec")
            ? Long.compare(prefs.getLong("played_" + b2.getName(), 0), prefs.getLong("played_" + a.getName(), 0))
            : pretty(a).compareToIgnoreCase(pretty(b2)));
        String last = prefs.getString("last", null);
        if (last != null && filter.equals("todos") && q.isEmpty()) {
            File lf = new File(gamesDir(), last);
            if (lf.exists()) listBox.addView(card(lf, true));
            else if (refMap().containsKey(last)) listBox.addView(card(new File(last), true));
        }
        if (games.isEmpty()) {
            TextView empty = tv(filter.equals("todos")
                ? "Todavía no hay juegos.\n\nToca ➕ Importar: 📂 Sin copiar guarda solo una referencia a tu .z64/.n64/.v64 o ZIP (no duplica), o importa copiando.\nOrange N64 no incluye juegos ni BIOS: cada quien importa los suyos."
                : "Nada por aquí con este filtro o búsqueda.", 16, MUTED, false);
            empty.setPadding(dp(16), dp(24), dp(16), dp(16));
            listBox.addView(empty);
        }
        for (File f : games) listBox.addView(card(f, false));
    }

    Bitmap coverBitmap(File f) {
        File cf = coverFile(f);
        if (!cf.exists()) return null;
        String key = cf.getAbsolutePath() + ":" + cf.lastModified() + ":" + cf.length();
        Bitmap cached = coverCache.get(key);
        if (cached != null) return cached;
        try {
            // Muestreo según tamaño real: una portada manual de varios MP ya
            // no se decodifica casi entera para una miniatura de 52dp.
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(cf.getAbsolutePath(), o);
            o.inJustDecodeBounds = false;
            o.inSampleSize = 1;
            while (o.outWidth / (o.inSampleSize * 2) >= 160 && o.outHeight / (o.inSampleSize * 2) >= 160)
                o.inSampleSize *= 2;
            Bitmap b = BitmapFactory.decodeFile(cf.getAbsolutePath(), o);
            if (b != null) coverCache.put(key, b);
            return b;
        } catch (Exception e) { return null; }
    }

    View card(File f, boolean cont) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setBackground(round(CARD, 18));
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        c.setLayoutParams(lp(-1, -2, 0, 0, 0, 12));
        c.setGravity(Gravity.CENTER_VERTICAL);
        Bitmap cover = coverBitmap(f);
        if (cover != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(cover);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(52), dp(68));
            ip.setMargins(0, 0, dp(12), 0);
            c.addView(iv, ip);
        } else {
            TextView icon = tv(cont ? "▶️" : "🎴", 30, TEXT, true);
            icon.setPadding(0, 0, dp(10), 0);
            c.addView(icon);
        }
        LinearLayout texts = new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(tv((cont ? "Continuar · " : "") + pretty(f), 18, TEXT, true));
        boolean ref = isRef(f);
        StringBuilder sub = new StringBuilder(String.format(Locale.US, "%.1f MB · %s%s",
            (ref ? refSize(f) : f.length()) / 1048576.0,
            f.getName().substring(f.getName().lastIndexOf('.') + 1).toUpperCase(Locale.ROOT),
            ref ? (refIsZip(f) ? " · 📦 ZIP sin duplicar" : " · 📂 sin copiar") : ""));
        if (!colOf(f).isEmpty()) sub.append(" · 🏷️ ").append(colOf(f));
        if (!tagsOf(f).isEmpty()) sub.append(" · #").append(tagsOf(f).replace(",", " #"));
        long secs = prefs.getLong("secs_" + f.getName(), 0);
        if (secs >= 60) sub.append(" · ⏱ ").append(fmtTime(secs));
        texts.addView(tv(sub.toString(), 13, MUTED, false));
        boolean fav = prefs.getStringSet("favs", new HashSet<>()).contains(f.getName());
        Button star = new Button(this); star.setText(fav ? "⭐" : "☆"); star.setBackgroundColor(0);
        star.setOnClickListener(v -> {
            Set<String> s = new HashSet<>(prefs.getStringSet("favs", new HashSet<>()));
            if (!s.remove(f.getName())) s.add(f.getName());
            prefs.edit().putStringSet("favs", s).apply(); refresh();
        });
        c.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        c.addView(star);
        c.setOnClickListener(v -> play(f));
        c.setOnLongClickListener(v -> { gameOptions(f); return true; });
        return c;
    }
    static String fmtTime(long secs) {
        if (secs < 3600) return (secs / 60) + " min";
        return String.format(Locale.US, "%dh %02dm", secs / 3600, (secs % 3600) / 60);
    }

    void gameOptions(File f) {
        List<String> items = new ArrayList<>(Arrays.asList(
            "▶ Jugar", "🎚 Perfil del juego (resolución/rendimiento)",
            "🏷️ Colección y etiquetas", "🖼 Portada manual (tu imagen)",
            "🌐 Portada online (al tocar, libretro-thumbnails)"));
        if (coverFile(f).exists()) items.add("🚫 Quitar portada");
        items.add("🗑 Eliminar de la biblioteca");
        new AlertDialog.Builder(this).setTitle(pretty(f))
            .setItems(items.toArray(new CharSequence[0]), (d, w) -> {
                String it = items.get(w);
                if (it.startsWith("▶")) play(f);
                else if (it.startsWith("🎚")) gameProfile(f);
                else if (it.startsWith("🏷️")) editColTags(f);
                else if (it.startsWith("🖼")) pickCover(f);
                else if (it.startsWith("🌐")) onlineCover(f);
                else if (it.startsWith("🚫")) {
                    coverFile(f).delete(); coverCache.clear(); refresh();
                    Toast.makeText(this, "Portada quitada", Toast.LENGTH_SHORT).show();
                } else confirmDelete(f);
            }).show();
    }
    void confirmDelete(File f) {
        boolean ref = isRef(f);
        new AlertDialog.Builder(this).setTitle(ref ? "¿Quitar de la biblioteca?" : "¿Eliminar?")
            .setMessage(ref ? "Solo se quita la referencia sin copiar de " + pretty(f) + ": tu archivo original NO se borra. Tus estados se conservan."
                : "Se borra la copia importada de " + pretty(f) + ". Tus estados se conservan.")
            .setPositiveButton(ref ? "Quitar" : "Eliminar", (d2, w2) -> {
                boolean gone;
                if (ref) { removeRef(f); gone = true; } else gone = f.delete();
                if (gone) {
                    coverFile(f).delete(); coverCache.clear();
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
    }

    // ---------- perfil por juego ----------
    void gameProfile(File f) {
        String[] res = {"Usar la global", "320x240 · más ligero", "640x480 · recomendado", "960x720 · más nítido"};
        String[] prof = {"Equilibrado", "Rendimiento (sin FB, puede romper efectos)",
            "Compatibilidad (FB síncrono, más lento)"};
        String[] skip = {"Sin frameskip", "Frameskip 1 (salta 1 de 2 presentaciones)",
            "Frameskip 2 (salta 2 de 3 presentaciones)"};
        int curRes = prefs.getInt("res_" + f.getName(), -1) + 1;
        int curProf = prefs.getInt("prof_" + f.getName(), 0);
        int curSkip = prefs.getInt("skip_" + f.getName(), 0);
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(8));
        box.addView(tv("Resolución de este juego", 15, TEXT, true));
        Spinner sRes = spinner(res, curRes); box.addView(sRes);
        box.addView(tv("Perfil", 15, TEXT, true));
        Spinner sProf = spinner(prof, curProf); box.addView(sProf);
        box.addView(tv("Frameskip de presentación", 15, TEXT, true));
        Spinner sSkip = spinner(skip, curSkip); box.addView(sSkip);
        box.addView(tv("Se aplica al abrir el juego. La emulación y el audio siguen completos con frameskip; solo se presentan menos fotogramas en pantalla.", 13, MUTED, false));
        new AlertDialog.Builder(this).setTitle("🎚 " + pretty(f)).setView(box)
            .setPositiveButton("Guardar", (d, w) -> {
                prefs.edit()
                    .putInt("res_" + f.getName(), sRes.getSelectedItemPosition() - 1)
                    .putInt("prof_" + f.getName(), sProf.getSelectedItemPosition())
                    .putInt("skip_" + f.getName(), sSkip.getSelectedItemPosition())
                    .apply();
                Toast.makeText(this, "Perfil guardado para " + pretty(f), Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("Cancelar", null).show();
    }
    Spinner spinner(String[] items, int sel) {
        Spinner s = new Spinner(this);
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(a);
        s.setSelection(Math.max(0, Math.min(sel, items.length - 1)));
        return s;
    }

    // ---------- colecciones y etiquetas ----------
    void editColTags(File f) {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(8));
        EditText col = new EditText(this); col.setHint("Colección (ej. Favoritos de infancia)");
        col.setText(colOf(f)); col.setSingleLine(true);
        EditText tags = new EditText(this); tags.setHint("Etiquetas separadas por comas (ej. carreras,2 jugadores)");
        tags.setText(tagsOf(f)); tags.setSingleLine(true);
        box.addView(col); box.addView(tags);
        new AlertDialog.Builder(this).setTitle("🏷️ " + pretty(f)).setView(box)
            .setPositiveButton("Guardar", (d, w) -> {
                prefs.edit()
                    .putString("col_" + f.getName(), col.getText().toString().trim())
                    .putString("tags_" + f.getName(), tags.getText().toString().trim())
                    .apply();
                refresh();
            })
            .setNegativeButton("Cancelar", null).show();
    }
    void collections() {
        TreeMap<String, Integer> cols = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (File f : allGameFiles()) if (!colOf(f).isEmpty())
            cols.merge(colOf(f), 1, Integer::sum);
        List<String> items = new ArrayList<>();
        items.add("🎮 Todas");
        for (Map.Entry<String, Integer> e : cols.entrySet())
            items.add("🏷️ " + e.getKey() + " (" + e.getValue() + ")");
        new AlertDialog.Builder(this).setTitle("🏷️ Colecciones")
            .setMessage(cols.isEmpty()
                ? "Aún no hay colecciones. Mantén pulsado un juego → Colección y etiquetas."
                : null)
            .setItems(items.toArray(new CharSequence[0]), (d, w) -> {
                filter = w == 0 ? "todos" : "col:" + new ArrayList<>(cols.keySet()).get(w - 1);
                refresh();
            }).show();
    }

    // ---------- portadas ----------
    void pickCover(File f) {
        pendingCoverGame = f;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType("image/*"); i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(i, REQ_COVER);
    }
    boolean saveCover(File f, Bitmap bmp) {
        if (bmp == null) return false;
        Bitmap scaled = bmp;
        int max = 512;
        if (bmp.getWidth() > max || bmp.getHeight() > max) {
            float r = Math.min((float) max / bmp.getWidth(), (float) max / bmp.getHeight());
            scaled = Bitmap.createScaledBitmap(bmp,
                Math.max(1, Math.round(bmp.getWidth() * r)),
                Math.max(1, Math.round(bmp.getHeight() * r)), true);
        }
        File target = coverFile(f);
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            if (!scaled.compress(Bitmap.CompressFormat.PNG, 100, out)) { tmp.delete(); return false; }
            out.flush(); out.getFD().sync();
        } catch (Exception e) { tmp.delete(); return false; }
        boolean ok = tmp.renameTo(target);
        if (!ok) tmp.delete();
        if (ok) coverCache.clear();
        return ok;
    }
    void onlineCover(File f) {
        Toast.makeText(this, "🌐 Buscando portada de " + pretty(f) + "…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            LinkedHashSet<String> names = new LinkedHashSet<>();
            names.add(pretty(f));
            names.add(pretty(f).replaceAll("\\s*\\([^)]*\\)", "").trim());
            names.add(pretty(f).replaceAll("\\s*\\[[^]]*\\]", "").trim());
            boolean ok = false;
            for (String name : names) {
                if (name.isEmpty() || ok) continue;
                HttpURLConnection c = null;
                try {
                    String url = "https://raw.githubusercontent.com/libretro-thumbnails/"
                        + URLEncoder.encode("Nintendo - Nintendo 64", "UTF-8").replace("+", "%20")
                        + "/master/Named_Boxarts/"
                        + URLEncoder.encode(name, "UTF-8").replace("+", "%20") + ".png";
                    c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(8000); c.setReadTimeout(10000);
                    c.setRequestProperty("User-Agent", "OrangeN64/1.2.3");
                    if (c.getResponseCode() != 200) continue;
                    if (c.getContentLengthLong() > 8L * 1024 * 1024) continue;
                    try (InputStream in = c.getInputStream()) {
                        byte[] data = readCapped(in, 8 * 1024 * 1024);
                        if (data == null || data.length < 8
                                || (data[0] & 0xFF) != 0x89 || data[1] != 'P') continue;
                        Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
                        if (bmp != null) ok = saveCover(f, bmp);
                    }
                } catch (Exception ignored) {
                } finally { if (c != null) c.disconnect(); }
            }
            final boolean okF = ok;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, okF ? "🖼 Portada puesta"
                    : "No se encontró portada online con ese nombre. Prueba la manual.",
                    Toast.LENGTH_LONG).show();
                if (okF) refresh();
            });
        }).start();
    }
    static byte[] readCapped(InputStream in, int cap) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[32768]; int n;
        while ((n = in.read(buf)) > 0) {
            if (out.size() + n > cap) return null;
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    void play(File f) {
        if (!gate()) return;
        prefs.edit().putString("last", f.getName())
            .putLong("played_" + f.getName(), System.currentTimeMillis())
            .putInt("plays_" + f.getName(), prefs.getInt("plays_" + f.getName(), 0) + 1)
            .apply();
        if (isRef(f)) { playRef(f); return; }
        Intent i = new Intent(this, EmulatorActivity.class);
        i.putExtra("rom", f.getAbsolutePath());
        i.putExtra("name", pretty(f));
        startActivity(i);
    }
    // Sin copiar: el nucleo necesita una ruta real, asi que SOLO ese juego
    // va a cache temporal mientras juegas y se borra al volver a la
    // biblioteca (o con Liberar espacio). Tu original no se toca.
    void playRef(File f) {
        String[] r = refMap().get(f.getName());
        if (r == null) { Toast.makeText(this, "Referencia perdida: vuelve a añadirlo sin copiar", Toast.LENGTH_LONG).show(); return; }
        Toast.makeText(this, "📂 Abriendo sin copiar…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            File dir = new File(getCacheDir(), "refgame"); deleteTree(dir); dir.mkdirs();
            File tmp = new File(dir, f.getName());
            boolean ok = false; String err = "";
            try {
                String uriS = r[0]; String entry = null;
                int cut = uriS.indexOf("|ZIP|");
                if (cut >= 0) { entry = uriS.substring(cut + 5); uriS = uriS.substring(0, cut); }
                try (InputStream raw = getContentResolver().openInputStream(Uri.parse(uriS))) {
                    if (raw == null) throw new IOException("sin flujo");
                    InputStream in = raw;
                    if (entry != null) {
                        ZipInputStream z = new ZipInputStream(raw); ZipEntry e; boolean found = false;
                        while ((e = z.getNextEntry()) != null) if (e.getName().equals(entry)) { found = true; break; }
                        if (!found) throw new IOException("no esta en el ZIP");
                        in = z;
                    }
                    try (FileOutputStream out = new FileOutputStream(tmp)) {
                        byte[] buf = new byte[65536]; int n; long total = 0;
                        byte[] head = new byte[4]; int headLen = 0;
                        while ((n = in.read(buf)) > 0) {
                            if (headLen < 4) { int take = Math.min(4 - headLen, n);
                                System.arraycopy(buf, 0, head, headLen, take); headLen += take; }
                            total += n;
                            if (total > MAX_ROM_BYTES) throw new IOException("demasiado grande");
                            out.write(buf, 0, n);
                        }
                        out.flush(); out.getFD().sync();
                        if (total <= 0 || !isN64Header(head)) throw new IOException("no es N64");
                    }
                }
                ok = true;
            } catch (Exception e) { err = String.valueOf(e.getMessage()); deleteTree(dir); }
            final boolean okF = ok; final String errF = err;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!okF) { Toast.makeText(this, "No se pudo abrir sin copiar (" + errF + "). ¿Sigue el archivo en su sitio?", Toast.LENGTH_LONG).show(); return; }
                Intent i = new Intent(this, EmulatorActivity.class);
                i.putExtra("rom", tmp.getAbsolutePath());
                i.putExtra("name", pretty(f));
                startActivity(i);
            });
        }).start();
    }

    // ---------- importar juegos ----------
    void pickGames() {
        if (!gate()) return;
        new AlertDialog.Builder(this).setTitle("➕ Importar juegos")
            .setMessage("📂 Sin copiar (recomendado): la biblioteca guarda solo una referencia a tu archivo o ZIP y no duplica espacio; al jugar, solo ese juego va a cache temporal y se borra al salir.\n\n📥 Copiando: el juego se copia dentro de Orange (pesa doble).")
            .setItems(new String[]{"📂 Añadir sin copiar (archivo o ZIP)", "📥 Importar copiando"}, (d, w) -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.setType("*/*"); i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                if (w == 0) {
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    startActivityForResult(i, REQ_REF);
                } else startActivityForResult(i, REQ_GAMES);
            }).show();
    }
    String uniqueRefName(String name) {
        Set<String> used = new HashSet<>(refMap().keySet());
        File[] fs = gamesDir().listFiles();
        if (fs != null) for (File f : fs) used.add(f.getName());
        if (!used.contains(name)) return name;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; ; i++) {
            String cand = base + " (" + i + ")" + ext;
            if (!used.contains(cand)) return cand;
        }
    }
    int registerRef(Uri u) {
        String name = displayName(u);
        if (name == null || !isImportable(name)) return 0;
        name = new File(name).getName().replaceAll("[\\/:*?\"<>|]", "_");
        try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
        if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            int ok = 0;
            try (InputStream in = getContentResolver().openInputStream(u);
                 ZipInputStream z = new ZipInputStream(in)) {
                if (in == null) return 0;
                ZipEntry e; byte[] buf = new byte[65536];
                while ((e = z.getNextEntry()) != null) {
                    if (e.isDirectory()) continue;
                    String base = new File(e.getName()).getName().replaceAll("[\\/:*?\"<>|]", "_");
                    String low = base.toLowerCase(Locale.ROOT);
                    if (!(low.endsWith(".z64") || low.endsWith(".n64") || low.endsWith(".v64"))) continue;
                    long total = 0; byte[] head = new byte[4]; int headLen = 0; int n;
                    while ((n = z.read(buf)) > 0) {
                        if (headLen < 4) { int take = Math.min(4 - headLen, n);
                            System.arraycopy(buf, 0, head, headLen, take); headLen += take; }
                        total += n; if (total > MAX_ROM_BYTES) break;
                    }
                    if (total <= 0 || total > MAX_ROM_BYTES || !isN64Header(head)) continue;
                    saveRef(uniqueRefName(base), u.toString() + "|ZIP|" + e.getName(), total);
                    ok++;
                }
            } catch (Exception ignored) {}
            return ok;
        }
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) return 0;
            byte[] head = new byte[4]; int got = 0, n;
            while (got < 4 && (n = in.read(head, got, 4 - got)) > 0) got += n;
            if (got < 4 || !isN64Header(head)) return 0;
        } catch (Exception e) { return 0; }
        long size = 0;
        try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.SIZE);
                if (i >= 0 && !c.isNull(i)) size = c.getLong(i);
            }
        } catch (Exception ignored) {}
        saveRef(uniqueRefName(name), u.toString(), size);
        return 1;
    }
    void liberarEspacio() {
        new Thread(() -> {
            long antes = dirSize(getCacheDir());
            File[] fs = getCacheDir().listFiles();
            if (fs != null) for (File f : fs) deleteTree(f);
            long copied = dirSize(gamesDir());
            int refs = refMap().size();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                new AlertDialog.Builder(this).setTitle("🧹 Liberar espacio")
                    .setMessage(String.format(Locale.US,
                        "Cache temporal borrada: %.1f MB (juego sin copiar en curso, capturas para compartir y respaldos temporales; tus capturas de la galería se conservan).\n\nJuegos importados copiando (datos): %.1f MB.\nJuegos sin copiar (referencia, no duplican): %d.\n\nEstados, partidas y portadas no se tocan. Si un juego copiado pesa mucho, elimínalo de la biblioteca y vuelve a añadirlo sin copiar.",
                        antes / 1048576.0, copied / 1048576.0, refs))
                    .setPositiveButton("Entendido", null).show();
            });
        }).start();
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        if (req == REQ_COVER && data.getData() != null && pendingCoverGame != null) {
            File game = pendingCoverGame; pendingCoverGame = null;
            Uri u = data.getData();
            new Thread(() -> {
                boolean ok = false;
                try (InputStream in = getContentResolver().openInputStream(u)) {
                    if (in != null) {
                        byte[] bytes = readCapped(in, 16 * 1024 * 1024);
                        if (bytes != null) {
                            Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                            ok = saveCover(game, bmp);
                        }
                    }
                } catch (Exception ignored) {}
                final boolean okF = ok;
                runOnUiThread(() -> {
                    Toast.makeText(this, okF ? "🖼 Portada puesta" : "No se pudo usar esa imagen",
                        Toast.LENGTH_SHORT).show();
                    if (okF) refresh();
                });
            }).start();
            return;
        }
        if (req == REQ_EXPORT && data.getData() != null) {
            Uri u = data.getData();
            new Thread(() -> {
                boolean ok = false;
                try {
                    File zip = buildBackupZip();
                    try (InputStream in = new FileInputStream(zip);
                         OutputStream out = getContentResolver().openOutputStream(u, "wt")) {
                        if (out == null) throw new IOException("sin destino");
                        copy(in, out);
                    }
                    ok = true;
                } catch (Exception ignored) {}
                final boolean okF = ok;
                runOnUiThread(() -> Toast.makeText(this,
                    okF ? "💾 Respaldo ZIP guardado (estados, partidas, portadas y ajustes; sin ROMs)"
                        : "No se pudo guardar el respaldo", Toast.LENGTH_LONG).show());
            }).start();
            return;
        }
        if (req == REQ_IMPORT && data.getData() != null) {
            Uri u = data.getData();
            new Thread(() -> {
                boolean ok = false; String msg = "";
                try {
                    File tmp = new File(getCacheDir(), "import-respaldo.zip");
                    try (InputStream in = getContentResolver().openInputStream(u);
                         FileOutputStream out = new FileOutputStream(tmp)) {
                        if (in == null) throw new IOException("sin flujo");
                        copyCapped(in, out, 512L * 1024 * 1024);
                    }
                    msg = restoreBackupZip(tmp);
                    ok = true;
                } catch (Exception e) { msg = String.valueOf(e.getMessage()); }
                final boolean okF = ok; final String msgF = msg;
                runOnUiThread(() -> {
                    Toast.makeText(this, okF ? "♻️ Respaldo restaurado: " + msgF
                        : "No se pudo restaurar (" + msgF + ")", Toast.LENGTH_LONG).show();
                    if (okF) { coverCache.clear(); applyTheme(); recreate(); }
                });
            }).start();
            return;
        }
        if (req == REQ_REF) {
            List<Uri> refUris = new ArrayList<>();
            if (data.getClipData() != null)
                for (int i = 0; i < data.getClipData().getItemCount(); i++) refUris.add(data.getClipData().getItemAt(i).getUri());
            else if (data.getData() != null) refUris.add(data.getData());
            new Thread(() -> {
                int ok = 0, bad = 0;
                for (Uri u : refUris) { int n = registerRef(u); if (n > 0) ok += n; else bad++; }
                final int okF = ok, badF = bad;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(this, "📂 Añadidos sin copiar: " + okF + (badF > 0
                        ? " · rechazados: " + badF + " (solo .z64/.n64/.v64 válidos o ZIP con ROMs)" : ""),
                        Toast.LENGTH_LONG).show();
                    refresh();
                });
            }).start();
            return;
        }
        if (req != REQ_GAMES) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null)
            for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        new Thread(() -> {
            int ok = 0, bad = 0;
            for (Uri u : uris) {
                String name = displayName(u);
                if (name == null || !isImportable(name)) { bad++; continue; }
                name = new File(name).getName().replaceAll("[\\/:*?\"<>|]", "_");
                if (!isImportable(name)) { bad++; continue; }
                if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                    int n = importZipGames(u); if (n > 0) ok += n; else bad++;
                    continue;
                }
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
                    ? " · rechazados: " + badF + " (solo .z64/.n64/.v64 válidos o ZIP con ROMs, máx. 128 MB)" : ""),
                    Toast.LENGTH_LONG).show();
                refresh();
            });
        }).start();
    }
    static final long MAX_ROM_BYTES = 128L * 1024 * 1024;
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
        return s.endsWith(".z64") || s.endsWith(".n64") || s.endsWith(".v64") || s.endsWith(".zip");
    }
    // ZIP con ROMs dentro: se extrae solo lo válido, atómico y sin sobrescribir.
    int importZipGames(Uri u) {
        int ok = 0;
        try (InputStream in = getContentResolver().openInputStream(u);
             ZipInputStream z = new ZipInputStream(in)) {
            if (in == null) return 0;
            ZipEntry e; byte[] buf = new byte[65536];
            while ((e = z.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String name = new File(e.getName()).getName().replaceAll("[\\/:*?\"<>|]", "_");
                String low = name.toLowerCase(Locale.ROOT);
                if (!(low.endsWith(".z64") || low.endsWith(".n64") || low.endsWith(".v64"))) continue;
                File target = uniqueFile(name);
                File tmp = new File(gamesDir(), ".import-" + System.nanoTime() + ".tmp");
                boolean done = false;
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    int n; long total = 0; byte[] head = new byte[4]; int headLen = 0;
                    while ((n = z.read(buf)) > 0) {
                        if (headLen < 4) { int take = Math.min(4 - headLen, n);
                            System.arraycopy(buf, 0, head, headLen, take); headLen += take; }
                        total += n;
                        if (total > MAX_ROM_BYTES) throw new IOException("demasiado grande");
                        out.write(buf, 0, n);
                    }
                    out.flush(); out.getFD().sync();
                    if (total <= 0 || !isN64Header(head)) throw new IOException("no es N64");
                    done = tmp.renameTo(target);
                } catch (Exception ex) { done = false; }
                finally { if (!done) tmp.delete(); }
                if (done) ok++;
            }
        } catch (Exception ignored) {}
        return ok;
    }
    static String pretty(File f) {
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        return (dot > 0 ? n.substring(0, dot) : n).replace('_', ' ');
    }
    static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536]; int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.flush();
    }
    static void copyCapped(InputStream in, OutputStream out, long cap) throws IOException {
        byte[] buf = new byte[65536]; int n; long total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > cap) throw new IOException("archivo demasiado grande");
            out.write(buf, 0, n);
        }
        out.flush();
    }

    // ---------- ajustes / temas / respaldo / webdav / actualizacion ----------
    void settings() {
        String[] items = {"🖥 Resolución interna global", "🎨 Tema",
            "💾 Exportar respaldo ZIP", "♻️ Importar respaldo ZIP",
            "☁️ Respaldo WebDAV (tu servidor)", "📂 Añadir sin copiar (sin duplicar)",
            "🧹 Liberar espacio", "🔄 Buscar actualización"};
        new AlertDialog.Builder(this).setTitle("⚙️ Ajustes")
            .setItems(items, (d, w) -> {
                if (w == 0) globalRes();
                else if (w == 1) themePicker();
                else if (w == 2) {
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.setType("application/zip");
                    i.putExtra(Intent.EXTRA_TITLE, "orange-n64-respaldo.zip");
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(i, REQ_EXPORT);
                } else if (w == 3) {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.setType("application/zip");
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(i, REQ_IMPORT);
                } else if (w == 4) webdavDialog();
                else if (w == 5) pickGames();
                else if (w == 6) liberarEspacio();
                else checkUpdate();
            }).show();
    }
    void globalRes() {
        String[] opts = {"320x240 · más ligero", "640x480 · recomendado", "960x720 · más nítido"};
        int cur = prefs.getInt("res", 1);
        if (cur < 0 || cur > 2) cur = 1;
        new AlertDialog.Builder(this).setTitle("🖥 Resolución interna global")
            .setSingleChoiceItems(opts, cur, (d, w) -> {
                prefs.edit().putInt("res", w).apply(); d.dismiss();
                Toast.makeText(this, "Resolución: " + opts[w] + " (se aplica al abrir el juego; cada juego puede tener la suya)",
                    Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("Cerrar", null).show();
    }
    void themePicker() {
        CharSequence[] names = new CharSequence[THEMES.length];
        for (int i = 0; i < THEMES.length; i++) names[i] = (String) THEMES[i][0];
        int cur = prefs.getInt("theme", 0);
        new AlertDialog.Builder(this).setTitle("🎨 Tema")
            .setSingleChoiceItems(names, cur, (d, w) -> {
                prefs.edit().putInt("theme", w).apply(); d.dismiss(); recreate();
            })
            .setNegativeButton("Cerrar", null).show();
    }

    File buildBackupZip() throws IOException {
        File zip = new File(getCacheDir(), "orange-n64-respaldo.zip");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(zip))) {
            z.putNextEntry(new ZipEntry("prefs.txt"));
            z.write(exportPrefs().getBytes("UTF-8"));
            z.closeEntry();
            for (String dir : new String[]{"states", "saves", "covers"}) {
                File d = new File(getFilesDir(), dir);
                File[] fs = d.listFiles();
                if (fs == null) continue;
                for (File f : fs) {
                    if (!f.isFile() || f.getName().endsWith(".tmp")) continue;
                    z.putNextEntry(new ZipEntry(dir + "/" + f.getName()));
                    try (InputStream in = new FileInputStream(f)) { copy(in, z); }
                    z.closeEntry();
                }
            }
        }
        return zip;
    }
    String exportPrefs() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            if (e.getKey().equals("webdav_pass")) continue; // la clave no viaja en el respaldo
            Object v = e.getValue();
            String type, val;
            if (v instanceof String) { type = "s"; val = (String) v; }
            else if (v instanceof Integer) { type = "i"; val = String.valueOf(v); }
            else if (v instanceof Long) { type = "l"; val = String.valueOf(v); }
            else if (v instanceof Boolean) { type = "b"; val = String.valueOf(v); }
            else if (v instanceof Float) { type = "f"; val = String.valueOf(v); }
            else if (v instanceof Set) {
                type = "set";
                StringBuilder j = new StringBuilder();
                for (Object o : (Set<?>) v) { if (j.length() > 0) j.append('\u0001'); j.append(o); }
                val = j.toString();
            } else continue;
            sb.append(esc(e.getKey())).append('\t').append(type).append('\t').append(esc(val)).append('\n');
        }
        return sb.toString();
    }
    static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
    }
    static String unesc(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                sb.append(n == 't' ? '\t' : n == 'n' ? '\n' : n == 'r' ? '\r' : n);
            } else sb.append(c);
        }
        return sb.toString();
    }
    String restoreBackupZip(File zip) throws IOException {
        int files = 0, keys = 0;
        long total = 0;
        try (ZipInputStream z = new ZipInputStream(new FileInputStream(zip))) {
            ZipEntry e; int count = 0;
            while ((e = z.getNextEntry()) != null) {
                if (++count > 2000) throw new IOException("demasiadas entradas");
                String name = e.getName();
                if (e.isDirectory()) continue;
                if (name.equals("prefs.txt")) {
                    byte[] data = readCapped(z, 4 * 1024 * 1024);
                    if (data == null) throw new IOException("ajustes demasiado grandes");
                    keys = importPrefs(new String(data, "UTF-8"));
                    continue;
                }
                String[] parts = name.split("/", 2);
                if (parts.length != 2 || !(parts[0].equals("states") || parts[0].equals("saves")
                        || parts[0].equals("covers"))) continue;
                String base = new File(parts[1]).getName();
                if (base.isEmpty() || base.contains("..")) continue;
                File dir = new File(getFilesDir(), parts[0]); dir.mkdirs();
                File target = new File(dir, base);
                File tmp = new File(dir, base + ".tmp");
                long written;
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    written = copyCappedCount(z, out, 64L * 1024 * 1024);
                    out.flush(); out.getFD().sync();
                }
                total += written;
                if (total > 512L * 1024 * 1024) { tmp.delete(); throw new IOException("respaldo demasiado grande"); }
                if (tmp.renameTo(target)) files++; else tmp.delete();
            }
        }
        if (files == 0 && keys == 0) throw new IOException("no es un respaldo de Orange N64");
        return files + " archivo(s), " + keys + " ajuste(s)";
    }
    static long copyCappedCount(InputStream in, OutputStream out, long cap) throws IOException {
        byte[] buf = new byte[65536]; int n; long total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > cap) throw new IOException("entrada demasiado grande");
            out.write(buf, 0, n);
        }
        out.flush();
        return total;
    }
    int importPrefs(String text) {
        SharedPreferences.Editor ed = prefs.edit();
        int keys = 0;
        for (String line : text.split("\n")) {
            String[] p = line.split("\t", 3);
            if (p.length != 3) continue;
            String key = unesc(p[0]), val = unesc(p[2]);
            if (key.equals("webdav_pass") || key.length() > 300) continue;
            try {
                switch (p[1]) {
                    case "s": ed.putString(key, val); break;
                    case "i": ed.putInt(key, Integer.parseInt(val)); break;
                    case "l": ed.putLong(key, Long.parseLong(val)); break;
                    case "b": ed.putBoolean(key, Boolean.parseBoolean(val)); break;
                    case "f": ed.putFloat(key, Float.parseFloat(val)); break;
                    case "set":
                        Set<String> set = new HashSet<>();
                        if (!val.isEmpty()) set.addAll(Arrays.asList(val.split("\u0001")));
                        ed.putStringSet(key, set); break;
                    default: continue;
                }
                keys++;
            } catch (Exception ignored) {}
        }
        ed.apply();
        return keys;
    }

    void webdavDialog() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(8));
        EditText url = new EditText(this);
        url.setHint("URL del archivo (https://tu-servidor/.../orange-n64-respaldo.zip)");
        url.setText(prefs.getString("webdav_url", "")); url.setSingleLine(true);
        EditText user = new EditText(this); user.setHint("Usuario WebDAV");
        user.setText(prefs.getString("webdav_user", "")); user.setSingleLine(true);
        EditText pass = new EditText(this); pass.setHint("Contraseña WebDAV");
        pass.setText(prefs.getString("webdav_pass", ""));
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(url); box.addView(user); box.addView(pass);
        box.addView(tv("Se sube/baja el mismo respaldo ZIP (sin ROMs y sin tu contraseña dentro). Solo se conecta cuando tocas Subir o Bajar. Usa https si tu servidor lo permite.", 13, MUTED, false));
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle("☁️ Respaldo WebDAV").setView(box)
            .setPositiveButton("⬆ Subir respaldo", null)
            .setNeutralButton("⬇ Bajar respaldo", null)
            .setNegativeButton("Cerrar", null).create();
        dlg.setOnShowListener(d -> {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                saveWebdav(url, user, pass); dlg.dismiss(); webdavTransfer(true);
            });
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                saveWebdav(url, user, pass); dlg.dismiss();
                new AlertDialog.Builder(this).setTitle("¿Bajar y restaurar?")
                    .setMessage("Se descargan estados, partidas, portadas y ajustes del servidor y reemplazan los actuales.")
                    .setPositiveButton("Bajar y restaurar", (d2, w2) -> webdavTransfer(false))
                    .setNegativeButton("Cancelar", null).show();
            });
        });
        dlg.show();
    }
    void saveWebdav(EditText url, EditText user, EditText pass) {
        prefs.edit().putString("webdav_url", url.getText().toString().trim())
            .putString("webdav_user", user.getText().toString().trim())
            .putString("webdav_pass", pass.getText().toString()).apply();
    }
    void webdavTransfer(boolean upload) {
        String urlS = prefs.getString("webdav_url", "");
        String user = prefs.getString("webdav_user", "");
        String pass = prefs.getString("webdav_pass", "");
        if (!urlS.startsWith("https://") && !urlS.startsWith("http://")) {
            Toast.makeText(this, "Pon la URL completa del archivo WebDAV (https://…)", Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, upload ? "☁️ Subiendo respaldo…" : "☁️ Bajando respaldo…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String result;
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(urlS).openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(60000);
                c.setRequestProperty("User-Agent", "OrangeN64/1.2.3");
                if (!user.isEmpty()) {
                    String auth = android.util.Base64.encodeToString(
                        (user + ":" + pass).getBytes("UTF-8"), android.util.Base64.NO_WRAP);
                    c.setRequestProperty("Authorization", "Basic " + auth);
                }
                if (upload) {
                    File zip = buildBackupZip();
                    c.setRequestMethod("PUT");
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/zip");
                    c.setFixedLengthStreamingMode(zip.length());
                    try (InputStream in = new FileInputStream(zip);
                         OutputStream out = c.getOutputStream()) { copy(in, out); }
                    int code = c.getResponseCode();
                    result = (code >= 200 && code < 300)
                        ? "☁️ Respaldo subido (" + (zip.length() / 1024) + " KB)"
                        : "El servidor respondió " + code + " al subir";
                } else {
                    c.setRequestMethod("GET");
                    int code = c.getResponseCode();
                    if (code != 200) result = "El servidor respondió " + code + " al bajar";
                    else {
                        File tmp = new File(getCacheDir(), "webdav-respaldo.zip");
                        try (InputStream in = c.getInputStream();
                             FileOutputStream out = new FileOutputStream(tmp)) {
                            copyCapped(in, out, 512L * 1024 * 1024);
                        }
                        result = "♻️ Respaldo restaurado: " + restoreBackupZip(tmp);
                    }
                }
            } catch (Exception e) {
                result = "WebDAV falló: " + e.getMessage();
            } finally { if (c != null) c.disconnect(); }
            final String r = result;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, r, Toast.LENGTH_LONG).show();
                if (!upload && r.startsWith("♻️")) { coverCache.clear(); applyTheme(); recreate(); }
            });
        }).start();
    }

    void checkUpdate() {
        Toast.makeText(this, "🔄 Comprobando en GitHub…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String msg; String link = null;
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(
                    "https://api.github.com/repos/zakponeck/orange-n64/releases/latest").openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(10000);
                c.setRequestProperty("User-Agent", "OrangeN64/1.2.3");
                c.setRequestProperty("Accept", "application/vnd.github+json");
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                String json;
                try (InputStream in = c.getInputStream()) {
                    byte[] data = readCapped(in, 1024 * 1024);
                    json = new String(data, "UTF-8");
                }
                String tag = jsonField(json, "tag_name");
                link = jsonField(json, "html_url");
                String latest = tag == null ? "" : tag.replaceFirst("^v", "");
                if (compareVer(latest, "1.2.3") > 0)
                    msg = "Hay una versión nueva: v" + latest + " (tienes v1.2.3).";
                else {
                    msg = "Ya tienes la última versión comprobada: v1.2.3"
                        + (latest.isEmpty() ? "" : " (GitHub: v" + latest + ")");
                    link = null;
                }
            } catch (Exception e) {
                msg = "No se pudo comprobar (sin red o GitHub no respondió). Tienes v1.2.3.";
                link = null;
            } finally { if (c != null) c.disconnect(); }
            final String m = msg, l = link;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                AlertDialog.Builder b = new AlertDialog.Builder(this)
                    .setTitle("🔄 Actualización").setMessage(m)
                    .setNegativeButton("Cerrar", null);
                if (l != null) b.setPositiveButton("Abrir descarga", (d, w) ->
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(l))));
                b.show();
            });
        }).start();
    }
    static String jsonField(String json, String field) {
        String needle = "\"" + field + "\"";
        int i = json.indexOf(needle);
        if (i < 0) return null;
        int colon = json.indexOf(':', i + needle.length());
        int q1 = json.indexOf('"', colon);
        int q2 = q1 < 0 ? -1 : json.indexOf('"', q1 + 1);
        return (q1 >= 0 && q2 > q1) ? json.substring(q1 + 1, q2) : null;
    }
    static int compareVer(String a, String b) {
        String[] pa = a.split("\\."), pb = b.split("\\.");
        for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
            int va = i < pa.length ? parseIntSafe(pa[i]) : 0;
            int vb = i < pb.length ? parseIntSafe(pb[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }
    static int parseIntSafe(String s) {
        try { return Integer.parseInt(s.replaceAll("[^0-9]", "")); }
        catch (Exception e) { return 0; }
    }

    // ---------- estadisticas y logros locales ----------
    void stats() {
        int games = 0, plays = 0; long secs = 0;
        TreeSet<String> cols = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        File best = null; long bestSecs = 0;
        for (File f : allGameFiles()) {
            games++;
            plays += prefs.getInt("plays_" + f.getName(), 0);
            long s = prefs.getLong("secs_" + f.getName(), 0);
            secs += s;
            if (s > bestSecs) { bestSecs = s; best = f; }
            if (!colOf(f).isEmpty()) cols.add(colOf(f));
        }
        int states = 0;
        File[] sf = new File(getFilesDir(), "states").listFiles();
        if (sf != null) for (File f : sf) if (f.getName().endsWith(".state")) states++;
        int shots = prefs.getInt("stat_shots", 0);
        int gifs = prefs.getInt("stat_gifs", 0);
        int mp4s = prefs.getInt("stat_mp4s", 0);
        int cheats = prefs.getInt("stat_cheats", 0);
        int favs = prefs.getStringSet("favs", new HashSet<>()).size();
        StringBuilder sb = new StringBuilder();
        sb.append("🎮 Juegos: ").append(games)
          .append("\n▶ Sesiones: ").append(plays)
          .append("\n⏱ Tiempo jugado: ").append(secs < 60 ? secs + " s" : fmtTime(secs));
        if (best != null && bestSecs >= 60)
            sb.append("\n🏆 Más jugado: ").append(pretty(best)).append(" (").append(fmtTime(bestSecs)).append(")");
        sb.append("\n💾 Estados guardados: ").append(states)
          .append("\n📸 Capturas: ").append(shots)
          .append(" · 🎞 GIF: ").append(gifs).append(" · 🎬 MP4: ").append(mp4s)
          .append("\n✨ Trucos aplicados: ").append(cheats)
          .append("\n⭐ Favoritos: ").append(favs)
          .append(" · 🏷️ Colecciones: ").append(cols.size());
        sb.append("\n\nLogros locales:");
        Object[][] ach = {
            {"Primer juego importado", games >= 1},
            {"Primera partida", plays >= 1},
            {"10 sesiones", plays >= 10},
            {"1 hora jugada", secs >= 3600},
            {"5 horas jugadas", secs >= 5 * 3600},
            {"Primer estado guardado", states >= 1},
            {"10 estados guardados", states >= 10},
            {"Primera captura", shots >= 1},
            {"Primer GIF o MP4", gifs + mp4s >= 1},
            {"Primer truco aplicado", cheats >= 1},
            {"5 favoritos", favs >= 5},
            {"3 colecciones", cols.size() >= 3},
        };
        for (Object[] a : ach)
            sb.append("\n").append((Boolean) a[1] ? "✅ " : "🔒 ").append(a[0]);
        new AlertDialog.Builder(this).setTitle("📊 Estadísticas")
            .setMessage(sb.toString())
            .setPositiveButton("Cerrar", null).show();
    }

    void credits() {
        new AlertDialog.Builder(this).setTitle("🍊 Orange N64 v1.2.3")
            .setMessage("Hecho por zakponeck\nvargvikernes05@gmail.com\n\n"
                + "Núcleo de emulación: Mupen64Plus (versión libretro mupen64plus-next) con GLideN64, "
                + "licencia GPL-2.0 o posterior. El texto completo va en la app y en el repositorio.\n\n"
                + "Portadas online opcionales: libretro-thumbnails (solo al tocar la opción).\n\n"
                + "Sin juegos ni BIOS incluidos: importa tus propios archivos .z64/.n64/.v64.\n"
                + "📂 Sin copiar: referencia a tu archivo/ZIP sin duplicar; 🧹 Liberar espacio en Ajustes. En partida, ☰ → Ocultar/mostrar botón por botón (el ☰ Menú nunca se oculta) y ↺ Reiniciar juego con confirmación.\n"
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
