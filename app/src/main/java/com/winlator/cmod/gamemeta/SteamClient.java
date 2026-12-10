package com.winlator.cmod.gamemeta;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/** Klien kecil untuk API publik toko Steam (tanpa API key). */
public class SteamClient {
    public static class App {
        public final int id;
        public final String name;

        public App(int id, String name) {
            this.id = id;
            this.name = name;
        }

        @Override
        public String toString() {
            return name + " (" + id + ")";
        }
    }

    private static final String UA = "Mozilla/5.0 (Linux; Android 13) WinlatorCoverFetcher/1.0";
    private static final int MAX_COVER_SIDE = 640;

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection)new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept-Language", "en-US,en;q=0.8");
        return c;
    }

    private static byte[] getBytes(String url, int maxBytes) throws IOException {
        HttpURLConnection c = open(url);
        try {
            if (c.getResponseCode() != 200) return null;
            try (InputStream in = new BufferedInputStream(c.getInputStream())) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n, total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > maxBytes) return null;
                    out.write(buf, 0, n);
                }
                return out.toByteArray();
            }
        }
        finally {
            c.disconnect();
        }
    }

    private static String getString(String url) throws IOException {
        byte[] bytes = getBytes(url, 2 * 1024 * 1024);
        return bytes == null ? null : new String(bytes, "UTF-8");
    }

    /** Unduh teks (mis. catalog.json). Null bila server menjawab selain 200. */
    public static String fetchText(String url) throws IOException {
        byte[] bytes = getBytes(url, 8 * 1024 * 1024);
        return bytes == null ? null : new String(bytes, "UTF-8");
    }

    /** Unduh gambar dari URL mana pun (mis. CDN SteamGridDB), diperkecil bila terlalu besar. */
    public static Bitmap downloadBitmap(String url) {
        if (url == null || url.isEmpty()) return null;
        try {
            byte[] data = getBytes(url, 6 * 1024 * 1024);
            if (data == null) return null;
            Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
            return bitmap != null ? scaleDown(bitmap) : null;
        }
        catch (IOException e) {
            return null;
        }
    }

    /** Cari game berdasarkan nama (maksimal 10 hasil dari Steam). */
    public static List<App> search(String term) throws IOException {
        List<App> result = new ArrayList<>();
        String json = getString("https://store.steampowered.com/api/storesearch/?term=" +
                URLEncoder.encode(term, "UTF-8") + "&l=english&cc=us");
        if (json == null) return result;
        try {
            JSONArray items = new JSONObject(json).optJSONArray("items");
            if (items == null) return result;
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.getJSONObject(i);
                if (!"app".equals(o.optString("type", "app"))) continue;
                int id = o.optInt("id", 0);
                String name = o.optString("name", "");
                if (id > 0 && !name.isEmpty()) result.add(new App(id, name));
            }
        }
        catch (JSONException e) {}
        return result;
    }

    /** Data dasar sebuah app (nama resmi, header_image). Null bila tidak ada. */
    public static JSONObject getAppData(int appId) throws IOException {
        String json = getString("https://store.steampowered.com/api/appdetails?appids=" + appId + "&l=english&filters=basic");
        if (json == null) return null;
        try {
            JSONObject root = new JSONObject(json).optJSONObject(String.valueOf(appId));
            if (root == null || !root.optBoolean("success", false)) return null;
            return root.optJSONObject("data");
        }
        catch (JSONException e) {
            return null;
        }
    }

    /** Unduh cover: capsule lebar dulu, lalu header, lalu poster; terakhir URL header_image dari appdetails. */
    public static Bitmap downloadCover(int appId, String headerImageUrl) {
        List<String> urls = new ArrayList<>();
        String[] files = {"capsule_616x353.jpg", "header.jpg", "library_600x900.jpg"};
        for (String f : files) {
            urls.add("https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/" + appId + "/" + f);
            urls.add("https://cdn.cloudflare.steamstatic.com/steam/apps/" + appId + "/" + f);
        }
        if (headerImageUrl != null && !headerImageUrl.isEmpty()) urls.add(headerImageUrl);

        for (String url : urls) {
            try {
                byte[] data = getBytes(url, 4 * 1024 * 1024);
                if (data == null) continue;
                Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
                if (bitmap != null) return scaleDown(bitmap);
            }
            catch (IOException e) {}
        }
        return null;
    }

    private static Bitmap scaleDown(Bitmap bitmap) {
        int max = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (max <= MAX_COVER_SIDE) return bitmap;
        float f = (float)MAX_COVER_SIDE / max;
        return Bitmap.createScaledBitmap(bitmap, Math.round(bitmap.getWidth() * f), Math.round(bitmap.getHeight() * f), true);
    }
}
