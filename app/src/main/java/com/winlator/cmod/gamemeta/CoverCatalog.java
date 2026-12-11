package com.winlator.cmod.gamemeta;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Katalog cover (catalog.json) yang dibuat GitHub Actions dari SteamGridDB.
 * Aplikasi hanya mengunduh JSON ini (tanpa API key) lalu mencocokkan game secara lokal.
 */
public class CoverCatalog {
    // GANTI dengan alamat catalog.json di repo katalog Anda (repo harus publik)
    public static final String CATALOG_URL = "https://raw.githubusercontent.com/nexidgame/winlator_thumbs/main/catalog.json";

    private static final String TAG = "CoverCatalog";
    private static final long REFRESH_MS = 12L * 60 * 60 * 1000;

    public static class Entry {
        public String title = "";
        public int year;
        public int steam;
        public final List<String> aliases = new ArrayList<>();
        public final List<String> exe = new ArrayList<>();
        public String cover = "";
        public String thumb = "";
    }

    private static List<Entry> entries;
    private static long updatedMs;
    private static boolean loaded;

    private static File cacheFile(Context context) {
        File dir = new File(context.getFilesDir(), "gamecovers");
        dir.mkdirs();
        return new File(dir, "catalog.json");
    }

    /** Unduh katalog bila cache belum ada / lebih tua dari 12 jam, lalu muat. Panggil dari thread latar belakang. */
    public static synchronized void refresh(Context context) {
        File file = cacheFile(context);
        boolean stale = !file.isFile() || System.currentTimeMillis() - file.lastModified() > REFRESH_MS;
        if (stale && !CATALOG_URL.contains("GANTI_")) {
            try {
                String json = SteamClient.fetchText(CATALOG_URL);
                if (json != null && json.trim().startsWith("{")) {
                    try (FileOutputStream out = new FileOutputStream(file)) {
                        out.write(json.getBytes("UTF-8"));
                    }
                }
            }
            catch (IOException e) {
                Log.w(TAG, "Gagal mengunduh katalog: " + e.getMessage());
            }
        }
        load(file);
    }

    private static void load(File file) {
        entries = null;
        loaded = false;
        if (!file.isFile()) return;
        try {
            JSONObject root = new JSONObject(readFile(file));
            updatedMs = root.optLong("updatedMs", 0);
            JSONArray games = root.optJSONArray("games");
            List<Entry> list = new ArrayList<>();
            if (games != null) {
                for (int i = 0; i < games.length(); i++) {
                    JSONObject o = games.getJSONObject(i);
                    Entry e = new Entry();
                    e.title = o.optString("title", "");
                    e.year = o.optInt("year", 0);
                    e.steam = o.optInt("steam", 0);
                    e.cover = o.optString("cover", "");
                    e.thumb = o.optString("thumb", "");
                    JSONArray al = o.optJSONArray("aliases");
                    if (al != null) for (int j = 0; j < al.length(); j++) e.aliases.add(al.getString(j));
                    JSONArray ex = o.optJSONArray("exe");
                    if (ex != null) for (int j = 0; j < ex.length(); j++) e.exe.add(ex.getString(j).toLowerCase(Locale.ROOT));
                    if (!e.title.isEmpty() && !e.cover.isEmpty()) list.add(e);
                }
            }
            entries = list;
            loaded = true;
        }
        catch (Exception e) {
            Log.e(TAG, "Katalog rusak", e);
        }
    }

    public static synchronized boolean isAvailable() {
        return loaded && entries != null;
    }

    /** Waktu pembaruan katalog (dari cache). Dipakai untuk mencoba lagi game yang sebelumnya tidak ditemukan. */
    public static synchronized long updatedMs(Context context) {
        if (!loaded) load(cacheFile(context));
        return loaded ? updatedMs : 0;
    }

    /** Cocokkan game: 1) Steam appid, 2) nama exe yang khas, 3) judul/alias yang sangat mirip. */
    public static synchronized Entry match(GameIdentifier.Hint hint) {
        if (!isAvailable()) return null;

        // Nama yang diketik pengguna didahulukan: judul/alias katalog yang sangat mirip
        if (hint.userName != null && !hint.userName.isEmpty()) {
            Entry byName = null;
            double bestScore = 0;
            for (Entry e : entries) {
                double score = GameMetaManager.similarity(hint.userName, e.title);
                for (String alias : e.aliases) score = Math.max(score, GameMetaManager.similarity(hint.userName, alias));
                if (better(score, e, bestScore, byName, hint.exeName)) { byName = e; bestScore = score; }
            }
            if (byName != null && bestScore >= 0.9) return byName;
        }

        if (hint.steamAppId > 0) {
            for (Entry e : entries) if (e.steam == hint.steamAppId) return e;
        }

        if (hint.exeName != null && !hint.exeName.isEmpty()) {
            String exe = hint.exeName.toLowerCase(Locale.ROOT);
            Entry found = null;
            double foundScore = -1;
            for (Entry e : entries) {
                if (!e.exe.contains(exe)) continue;
                double score = bestNameScore(hint, e);
                if (found == null || score > foundScore) { found = e; foundScore = score; }
            }
            if (found != null) return found;
        }

        Entry best = null;
        double bestScore = 0;
        for (Entry e : entries) {
            double score = bestNameScore(hint, e);
            if (better(score, e, bestScore, best, hint.exeName)) { best = e; bestScore = score; }
        }
        return bestScore >= 0.9 ? best : null;
    }

    // Entri yang mencantumkan exe tapi exe game ini tidak termasuk di dalamnya kemungkinan versi game yang lain
    // (mis. NFS Most Wanted 2005 yang ber-exe speed.exe vs versi 2012). Pada skor yang sama, yang tidak bentrok menang.
    private static boolean exeConflict(Entry e, String exeName) {
        if (e.exe.isEmpty()) return false;
        return exeName == null || !e.exe.contains(exeName.toLowerCase(Locale.ROOT));
    }

    private static boolean better(double score, Entry e, double bestScore, Entry best, String exeName) {
        if (best == null) return score > 0;
        if (score > bestScore + 1e-9) return true;
        if (Math.abs(score - bestScore) <= 1e-9) return exeConflict(best, exeName) && !exeConflict(e, exeName);
        return false;
    }

    private static double bestNameScore(GameIdentifier.Hint hint, Entry e) {
        double best = 0;
        int n = 0;
        for (String name : hint.names) {
            if (n++ >= 4) break;
            best = Math.max(best, GameMetaManager.similarity(name, e.title));
            for (String alias : e.aliases) best = Math.max(best, GameMetaManager.similarity(name, alias));
        }
        return best;
    }

    private static String readFile(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), "UTF-8");
        }
    }
}
