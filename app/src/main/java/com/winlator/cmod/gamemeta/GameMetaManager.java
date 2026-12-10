package com.winlator.cmod.gamemeta;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.winlator.cmod.container.Shortcut;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Mengenali game lalu mengisi nama resmi + cover secara otomatis.
 * Urutan sumber: 1) katalog JSON (SteamGridDB, lewat GitHub)  2) Steam bila appid diketahui pasti dari file game.
 * Hasil disimpan di [Extra Data] file .desktop: gameTitle, steamAppId, metaSource, metaStatus, metaChecked, coverSource (auto | user).
 */
public class GameMetaManager {
    public static class Match {
        public final SteamClient.App app;
        public final double score;

        Match(SteamClient.App app, double score) {
            this.app = app;
            this.score = score;
        }
    }

    private static final String TAG = "GameMetaManager";
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Set<String> IN_FLIGHT = Collections.synchronizedSet(new HashSet<String>());
    private static final long RETRY_MS = 7L * 24 * 60 * 60 * 1000;
    private static final double AUTO_THRESHOLD = 0.85;

    // Pencarian Steam berdasarkan NAMA bisa memilih versi yang salah (mis. NFS Most Wanted 2005 vs 2012),
    // jadi dimatikan. Steam hanya dipakai bila appid diketahui pasti dari file game (steam_appid.txt / appmanifest).
    private static final boolean USE_STEAM_NAME_SEARCH = false;

    private static final Set<String> STOP_WORDS = new HashSet<>(Arrays.asList(
            "the", "edition", "definitive", "director", "directors", "cut", "goty", "game", "year", "remastered",
            "remaster", "complete", "deluxe", "ultimate", "standard", "digital", "s", "version", "special",
            "enhanced", "gold", "anniversary"));

    public static boolean needsResolve(Context context, Shortcut s) {
        if ("ok".equals(s.getExtra("metaStatus"))) return false;
        long checked = parseLong(s.getExtra("metaChecked"));
        if (checked == 0) return true;
        if (CoverCatalog.updatedMs(context) > checked) return true;   // katalog lebih baru dari pengecekan terakhir
        return System.currentTimeMillis() - checked > RETRY_MS;
    }

    /** Proses satu per satu di latar belakang; onChanged dipanggil di thread utama bila ada yang berubah. */
    public static void autoResolve(Context context, List<Shortcut> shortcuts, final Runnable onChanged) {
        final Context app = context.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());

        final List<Shortcut> todo = new ArrayList<>();
        for (Shortcut s : new ArrayList<>(shortcuts)) {
            if (needsResolve(app, s) && IN_FLIGHT.add(s.file.getPath())) todo.add(s);
        }
        if (todo.isEmpty()) return;

        // Satu antrean: unduh/muat katalog dulu, baru proses tiap game
        EXEC.execute(() -> CoverCatalog.refresh(app));
        for (final Shortcut s : todo) {
            final String key = s.file.getPath();
            EXEC.execute(() -> {
                try {
                    if (resolveOne(app, s) && onChanged != null) main.post(onChanged);
                    Thread.sleep(300);
                }
                catch (IOException e) {
                    Log.w(TAG, "Offline / gagal menghubungi server: " + e.getMessage());
                }
                catch (Exception e) {
                    Log.e(TAG, "Gagal mengenali " + key, e);
                }
                finally {
                    IN_FLIGHT.remove(key);
                }
            });
        }
    }

    private static boolean resolveOne(Context context, Shortcut s) throws IOException {
        GameIdentifier.Hint hint = GameIdentifier.identify(s);

        // 1) Katalog (cover SteamGridDB)
        CoverCatalog.Entry entry = CoverCatalog.match(hint);
        if (entry != null) return applyCatalog(s, entry);

        // 2) Steam, hanya bila appid pasti (atau pencarian nama bila diaktifkan)
        SteamClient.App app = null;
        String source = hint.source;
        if (hint.steamAppId > 0) {
            String name = hint.steamName;
            if (name == null) {
                JSONObject data = SteamClient.getAppData(hint.steamAppId);
                if (data != null) name = data.optString("name", null);
            }
            if (name == null) name = hint.names.isEmpty() ? s.name : hint.names.get(0);
            app = new SteamClient.App(hint.steamAppId, name);
        }
        else if (USE_STEAM_NAME_SEARCH) {
            Match m = bestMatch(hint.names);
            if (m != null && m.score >= AUTO_THRESHOLD) {
                app = m.app;
                source = "name";
            }
        }
        if (app != null) {
            applyApp(context, s, app, source, false);
            return true;
        }

        // Belum ada katalog (offline / alamat belum diisi): jangan ditandai selesai, coba lagi nanti
        if (!CoverCatalog.isAvailable()) return false;

        s.putExtra("metaChecked", String.valueOf(System.currentTimeMillis()));
        s.putExtra("metaStatus", "notfound");
        s.saveData();
        return false;
    }

    /** Terapkan entri katalog: judul resmi + cover (cover buatan pengguna tidak ditimpa). */
    private static boolean applyCatalog(Shortcut s, CoverCatalog.Entry entry) {
        boolean hasUserCover = s.getCoverArt() != null && !"auto".equals(s.getExtra("coverSource"));
        Bitmap cover = null;
        if (!hasUserCover) {
            cover = SteamClient.downloadBitmap(entry.cover);
            if (cover == null) cover = SteamClient.downloadBitmap(entry.thumb);
            if (cover == null) return false;   // gagal unduh (mis. offline): coba lagi nanti
        }

        if (!"user".equals(s.getExtra("titleSource"))) s.putExtra("gameTitle", cleanTitle(entry.title));
        s.putExtra("steamAppId", entry.steam > 0 ? String.valueOf(entry.steam) : null);
        s.putExtra("metaSource", "catalog");
        s.putExtra("metaStatus", "ok");
        s.putExtra("metaChecked", String.valueOf(System.currentTimeMillis()));
        if (cover != null) {
            s.saveCustomCoverArt(cover);
            s.putExtra("coverSource", "auto");
        }
        s.saveData();
        return true;
    }

    /** Terapkan game Steam: judul resmi + cover Steam (cover buatan pengguna tidak ditimpa kecuali overwriteCover). */
    public static void applyApp(Context context, Shortcut s, SteamClient.App app, String source, boolean overwriteCover) {
        if (!"user".equals(s.getExtra("titleSource"))) s.putExtra("gameTitle", cleanTitle(app.name));
        s.putExtra("steamAppId", String.valueOf(app.id));
        s.putExtra("metaSource", source);
        s.putExtra("metaStatus", "ok");
        s.putExtra("metaChecked", String.valueOf(System.currentTimeMillis()));

        boolean hasUserCover = s.getCoverArt() != null && !"auto".equals(s.getExtra("coverSource"));
        if (overwriteCover || !hasUserCover) {
            String header = null;
            try {
                JSONObject data = SteamClient.getAppData(app.id);
                if (data != null) header = data.optString("header_image", null);
            }
            catch (IOException e) {}

            Bitmap cover = SteamClient.downloadCover(app.id, header);
            if (cover != null) {
                s.saveCustomCoverArt(cover);
                s.putExtra("coverSource", "auto");
            }
        }
        s.saveData();
    }

    private static String cleanTitle(String name) {
        return name == null ? "" : name.replaceAll("[\u2122\u00AE\u00A9\r\n]", "").trim();
    }

    // ---------------------------------------------------------------
    // Pencocokan nama
    // ---------------------------------------------------------------
    private static Match bestMatch(List<String> names) throws IOException {
        Match best = null;
        int tries = 0;
        for (String n : names) {
            if (tries++ >= 3) break;
            if (norm(n).length() < 2) continue;
            for (SteamClient.App a : SteamClient.search(n)) {
                double score = similarity(n, a.name);
                if (best == null || score > best.score) best = new Match(a, score);
            }
            if (best != null && best.score >= 0.95) break;
        }
        return best;
    }

    static String norm(String s) {
        if (s == null) return "";
        s = s.toLowerCase(Locale.ROOT).replace("&", " and ");
        s = s.replaceAll("[\u2122\u00AE\u00A9]", "");
        s = s.replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        StringBuilder sb = new StringBuilder();
        for (String t : s.split(" ")) {
            if (t.isEmpty() || STOP_WORDS.contains(t)) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(t);
        }
        return sb.toString();
    }

    static double similarity(String a, String b) {
        String x = norm(a), y = norm(b);
        if (x.isEmpty() || y.isEmpty()) return 0;
        if (x.equals(y)) return 1.0;
        if (x.replace(" ", "").equals(y.replace(" ", ""))) return 0.98;

        Set<String> tx = new HashSet<>(Arrays.asList(x.split(" ")));
        Set<String> ty = new HashSet<>(Arrays.asList(y.split(" ")));
        int inter = 0;
        for (String t : tx) if (ty.contains(t)) inter++;
        int union = tx.size() + ty.size() - inter;
        return union == 0 ? 0 : (double)inter / union;
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s); }
        catch (Exception e) { return 0; }
    }
}
