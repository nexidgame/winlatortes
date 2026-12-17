package com.winlator.cmod;

import static androidx.core.content.ContextCompat.getSystemService;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.os.Environment;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.documentfile.provider.DocumentFile;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.navigation.NavigationView;
import com.winlator.cmod.R;
import com.winlator.cmod.gamemeta.GameMetaManager;
import com.winlator.cmod.container.Container;
import com.winlator.cmod.container.ContainerManager;
import com.winlator.cmod.container.Shortcut;
import com.winlator.cmod.contentdialog.ContentDialog;
import com.winlator.cmod.contentdialog.ShortcutSettingsDialog;
import com.winlator.cmod.contents.ContentsManager;
import com.winlator.cmod.core.FileUtils;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class ShortcutsFragment extends Fragment {
    // Urutan daftar game
    private static final int SORT_RECENT_PLAYED = 0;
    private static final int SORT_MOST_PLAYED = 1;
    private static final int SORT_RECENT_ADDED = 2;
    private static final int SORT_NAME_AZ = 3;
    private static final int SORT_NAME_ZA = 4;
    private static final int[] SORT_LABELS = {
            R.string.gl_sort_recent_played, R.string.gl_sort_most_played, R.string.gl_sort_recent_added,
            R.string.gl_sort_name_az, R.string.gl_sort_name_za
    };

    // Kunci SharedPreferences. Total waktu main memakai data bawaan aplikasi ("playtime_stats").
    private static final String PREF_SORT = "shortcuts_sort_mode";
    private static final String PREF_LAST = "gl_last_played_";

    private RecyclerView recyclerView;
    private TextView emptyTextView;
    private TextView countText;
    private TextView sortText;
    private TextView titleText;
    private View headerRow;
    private ImageButton btnSearch;
    private ImageButton btnSettings;
    private View sortLayout;
    private ImageView sortIcon;
    private Boolean lastLandscape = null;

    // Judul game yang panjang berjalan (marquee) pada kartu yang terakhir disentuh; pilihan disimpan
    // sehingga tetap berjalan setelah game dimainkan / aplikasi ditutup dan dibuka lagi.
    private static final String PREF_MARQUEE = "gl_marquee_path";
    private String selectedPath;
    private EditText searchBox;
    private ContainerManager manager;
    private ArrayList<Shortcut> allShortcuts = new ArrayList<>();
    private int sortMode = SORT_RECENT_PLAYED;
    private String query = "";

    // Mode layar penuh "< My Games"
    private static final String STATE_FULL = "gl_full_mode";
    private boolean fullMode = false;
    private OnBackPressedCallback fullBack;
    // Nilai asli jarak atas tiap induk tampilan, untuk dikembalikan
    private final java.util.Map<View, int[]> savedTop = new java.util.HashMap<>();

    // Cover & nama resmi otomatis (katalog SteamGridDB + Steam). Ubah ke false untuk mematikan pengambilan otomatis.
    private static final boolean AUTO_FETCH_COVERS = true;
    private final android.os.Handler uiHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable refreshRunnable = this::applyFilter;

    private void scheduleRefresh() {
        uiHandler.removeCallbacks(refreshRunnable);
        uiHandler.postDelayed(refreshRunnable, 800);
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setHasOptionsMenu(false);
        if (savedInstanceState != null) fullMode = savedInstanceState.getBoolean(STATE_FULL, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        manager = new ContainerManager(getContext());
        loadShortcutsList();
        ((AppCompatActivity)getActivity()).getSupportActionBar().setTitle(R.string.shortcuts);

        // Tombol kembali HP: keluar dari mode penuh dulu
        fullBack = new OnBackPressedCallback(fullMode) {
            @Override public void handleOnBackPressed() { setFullMode(false); }
        };
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), fullBack);
        titleText.setOnClickListener(v -> setFullMode(!fullMode));
        applyLibraryBackground();
        if (fullMode) setFullMode(true);
    }

    private void setFullMode(boolean full) {
        fullMode = full;
        if (fullBack != null) fullBack.setEnabled(full);
        titleText.setCompoundDrawablesRelativeWithIntrinsicBounds(full ? R.drawable.ic_gl_back : 0, 0, 0, 0);
        titleText.setCompoundDrawablePadding(dp(6));
        applySystemBars(full);
    }

    // Latar gradasi yang sama untuk mode biasa dan penuh, di tema gelap maupun terang
    private void applyLibraryBackground() {
        View root = getView();
        if (root == null) return;
        int title = titleText.getCurrentTextColor();
        boolean darkTheme = android.graphics.Color.red(title) > 128;
        root.setBackground(new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            darkTheme ? new int[]{0xFF2A2A2A, 0xFF0F0F10} : new int[]{0xFFF7F7F8, 0xFFE9E9EC}));
    }

    // Sembunyikan / tampilkan bar atas aplikasi dan bar sistem
    private void applySystemBars(boolean full) {
        AppCompatActivity activity = (AppCompatActivity)getActivity();
        if (activity == null) return;
        ActionBar bar = activity.getSupportActionBar();
        if (bar != null) {
            if (full) bar.hide();
            else bar.show();
        }
        android.view.Window window = activity.getWindow();
        // Landscape: atas penuh. Portrait: status bar tetap ada. Navigasi HP selalu tampil.
        boolean landscape = getResources().getConfiguration().orientation
            == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        boolean topFull = full && landscape;
        // Pakai juga area kamera/poni, dan jangan sisakan ruang untuk bar sistem
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            android.view.WindowManager.LayoutParams params = window.getAttributes();
            params.layoutInDisplayCutoutMode = topFull
                ? android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                : android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
            window.setAttributes(params);
        }
        View root = getView();
        if (topFull && root != null) root.post(this::removeTopSpace);
        else restoreTopSpace();
        WindowInsetsControllerCompat insets = WindowCompat.getInsetsController(activity.getWindow(), activity.getWindow().getDecorView());
        insets.show(WindowInsetsCompat.Type.navigationBars());
        if (topFull) {
            insets.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            insets.hide(WindowInsetsCompat.Type.statusBars());
        }
        else insets.show(WindowInsetsCompat.Type.statusBars());
    }

    @Override
    public void onConfigurationChanged(@NonNull android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // HP diputar: atur ulang bar sesuai orientasi
        if (fullMode) applySystemBars(true);
    }

    // Latar asli jendela & induk tampilan, untuk dikembalikan
    private final java.util.Map<View, android.graphics.drawable.Drawable> savedBackgrounds = new java.util.HashMap<>();
    private final java.util.Map<androidx.drawerlayout.widget.DrawerLayout, android.graphics.drawable.Drawable> savedStatusBg = new java.util.HashMap<>();
    private android.graphics.drawable.Drawable savedWindowBg;

    // Sisi kiri (area poni) disamakan dengan latar tengah
    private void blendSideArea(View root) {
        if (savedWindowBg != null || root.getBackground() == null) return;
        android.view.Window window = requireActivity().getWindow();
        View decor = window.getDecorView();
        savedWindowBg = decor.getBackground();
        window.setBackgroundDrawable(root.getBackground().getConstantState().newDrawable());
        for (android.view.ViewParent p = root.getParent(); p instanceof View && p != decor; p = p.getParent()) {
            View v = (View)p;
            savedBackgrounds.put(v, v.getBackground());
            v.setBackground(null);
            if (v instanceof androidx.drawerlayout.widget.DrawerLayout) {
                androidx.drawerlayout.widget.DrawerLayout drawer = (androidx.drawerlayout.widget.DrawerLayout)v;
                savedStatusBg.put(drawer, drawer.getStatusBarBackgroundDrawable());
                drawer.setStatusBarBackground((android.graphics.drawable.Drawable)null);
            }
        }
    }

    private void restoreSideArea() {
        if (savedWindowBg == null || getActivity() == null) return;
        getActivity().getWindow().setBackgroundDrawable(savedWindowBg);
        for (java.util.Map.Entry<View, android.graphics.drawable.Drawable> e : savedBackgrounds.entrySet()) {
            e.getKey().setBackground(e.getValue());
        }
        for (java.util.Map.Entry<androidx.drawerlayout.widget.DrawerLayout, android.graphics.drawable.Drawable> e : savedStatusBg.entrySet()) {
            e.getKey().setStatusBarBackground(e.getValue());
        }
        savedBackgrounds.clear();
        savedStatusBg.clear();
        savedWindowBg = null;
    }

    private void removeTopSpace() {
        View root = getView();
        if (!fullMode || root == null) return;
        blendSideArea(root);
        for (android.view.ViewParent p = root.getParent(); p instanceof View; p = p.getParent()) {
            View v = (View)p;
            android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
            android.view.ViewGroup.MarginLayoutParams margin = lp instanceof android.view.ViewGroup.MarginLayoutParams
                ? (android.view.ViewGroup.MarginLayoutParams)lp : null;
            if (!savedTop.containsKey(v)) {
                savedTop.put(v, new int[]{v.getPaddingTop(), margin != null ? margin.topMargin : 0, v.getFitsSystemWindows() ? 1 : 0});
            }
            v.setFitsSystemWindows(false);
            v.setPadding(v.getPaddingLeft(), 0, v.getPaddingRight(), v.getPaddingBottom());
            if (margin != null && margin.topMargin != 0) {
                margin.topMargin = 0;
                v.setLayoutParams(margin);
            }
        }
    }

    private void restoreTopSpace() {
        restoreSideArea();
        for (java.util.Map.Entry<View, int[]> entry : savedTop.entrySet()) {
            View v = entry.getKey();
            int[] old = entry.getValue();
            v.setFitsSystemWindows(old[2] == 1);
            v.setPadding(v.getPaddingLeft(), old[0], v.getPaddingRight(), v.getPaddingBottom());
            if (v.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
                android.view.ViewGroup.MarginLayoutParams margin = (android.view.ViewGroup.MarginLayoutParams)v.getLayoutParams();
                margin.topMargin = old[1];
                v.setLayoutParams(margin);
            }
        }
        savedTop.clear();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_FULL, fullMode);
    }

    @Override
    public void onDestroyView() {
        // Pindah ke menu lain: kembalikan bar seperti semula
        uiHandler.removeCallbacks(refreshRunnable);
        if (fullMode) applySystemBars(false);
        super.onDestroyView();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (fullMode) applySystemBars(true);
        // Kembali dari game: segarkan urutan & teks waktu main
        if (manager != null && recyclerView != null) applyFilter();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.shortcuts_fragment, container, false);
        recyclerView = root.findViewById(R.id.RecyclerView);
        emptyTextView = root.findViewById(R.id.TVEmptyText);
        countText = root.findViewById(R.id.TVGamesCount);
        sortText = root.findViewById(R.id.TVSort);
        searchBox = root.findViewById(R.id.ETSearch);
        titleText = root.findViewById(R.id.TVGamesTitle);
        headerRow = root.findViewById(R.id.LLGamesHeader);
        btnSearch = root.findViewById(R.id.BTSearch);
        btnSettings = root.findViewById(R.id.BTSettings);
        sortLayout = root.findViewById(R.id.LLSort);
        sortIcon = root.findViewById(R.id.IVSortIcon);
        selectedPath = prefs().getString(PREF_MARQUEE, null);

        Context ctx = recyclerView.getContext();
        final GridLayoutManager gridManager = new GridLayoutManager(ctx, 2);
        recyclerView.setLayoutManager(gridManager);
        // Ukuran kartu dibuat tetap (sama seperti portrait); jumlah kartu per baris mengikuti lebar layar,
        // rata kiri sejajar dengan judul. Dihitung ulang tiap lebar berubah (rotasi, split screen).
        recyclerView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            final int width = right - left;
            if (width <= 0 || width == oldRight - oldLeft) return;
            v.post(() -> applyGrid(gridManager, width));
        });
        applyGrid(gridManager, ctx.getResources().getDisplayMetrics().widthPixels);
        recyclerView.addItemDecoration(new GridSpacing(Math.round(6 * ctx.getResources().getDisplayMetrics().density)));

        sortMode = prefs().getInt(PREF_SORT, SORT_RECENT_PLAYED);
        if (sortMode < 0 || sortMode >= SORT_LABELS.length) sortMode = SORT_RECENT_PLAYED;
        updateSortLabel();

        root.findViewById(R.id.BTSearch).setOnClickListener(v -> toggleSearch());
        root.findViewById(R.id.BTSettings).setOnClickListener(v -> openSettings());
        root.findViewById(R.id.LLSort).setOnClickListener(this::showSortMenu);
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                query = s.toString().trim().toLowerCase();
                applyFilter();
            }
        });
        return root;
    }

    public void loadShortcutsList() {
        ArrayList<Shortcut> shortcuts = manager.loadShortcuts();

        // Validate and remove corrupted shortcuts
        shortcuts.removeIf(shortcut -> shortcut == null || shortcut.file == null || shortcut.file.getName().isEmpty());

        allShortcuts = shortcuts;
        applyFilter();

        if (AUTO_FETCH_COVERS && getContext() != null) {
            GameMetaManager.autoResolve(getContext(), allShortcuts, this::scheduleRefresh);
        }
    }

    // ---------------------------------------------------------------
    // Daftar: filter, urutan, grid
    // ---------------------------------------------------------------
    private SharedPreferences prefs() {
        return PreferenceManager.getDefaultSharedPreferences(requireContext());
    }

    // Ukuran mengikuti GameHub.
    // Portrait: kolom melebar mengisi lebar layar (minimal 2) -> kartu sekitar 174dp.
    // Landscape: kartu tetap 142dp + jarak 12dp, margin kiri 24dp sejajar judul, jumlah kartu per baris mengikuti lebar layar.
    private void applyGrid(GridLayoutManager manager, int widthPx) {
        if (recyclerView == null || getContext() == null) return;
        float density = getResources().getDisplayMetrics().density;
        int minPad = Math.round(10 * density);
        boolean landscape = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;

        int span, padLeft, padRight;
        if (landscape) {
            int cardOuter = Math.round(154 * density);
            padLeft = Math.round(18 * density);
            span = Math.max(2, (widthPx - padLeft - minPad + Math.round(3 * density)) / cardOuter);
            padRight = Math.max(minPad, widthPx - padLeft - span * cardOuter);
        }
        else {
            span = Math.max(2, (int)((widthPx / density) / 190f));
            padLeft = minPad;
            padRight = minPad;
        }

        if (manager.getSpanCount() != span) manager.setSpanCount(span);
        if (recyclerView.getPaddingLeft() != padLeft || recyclerView.getPaddingRight() != padRight) {
            recyclerView.setPadding(padLeft, recyclerView.getPaddingTop(), padRight, recyclerView.getPaddingBottom());
        }

        if (lastLandscape == null || lastLandscape != landscape) {
            lastLandscape = landscape;
            applyHeaderStyle(landscape);
            if (recyclerView.getAdapter() != null) recyclerView.getAdapter().notifyDataSetChanged();
        }
    }

    // Teks berjalan tanpa jeda hanya untuk kartu terpilih; nama panjang di kartu lain memudar di ujung
    private static void applyMarquee(final TextView title, final String name, final boolean on) {
        title.setTag(null);   // hentikan animasi sebelumnya
        title.setSingleLine(true);
        title.setHorizontallyScrolling(true);
        title.setEllipsize(null);   // tanpa "..."
        title.setText(name);
        title.scrollTo(0, 0);
        title.getPaint().setShader(null);

        Runnable scroller = new Runnable() {
            private float loop = 0;
            private long start;

            @Override
            public void run() {
                if (title.getTag() != this) return;
                if (!on) {
                    fadeRight(title, 0);
                    return;
                }
                if (loop == 0) {
                    int space = title.getWidth() - title.getCompoundPaddingLeft() - title.getCompoundPaddingRight();
                    if (space > 0) {
                        if (title.getPaint().measureText(name) <= space) return;   // nama pendek, diam saja
                        // jarak antar pengulangan sekitar 32dp
                        int spaces = Math.max(1, Math.round(32 * title.getResources().getDisplayMetrics().density / title.getPaint().measureText(" ")));
                        String gap = new String(new char[spaces]).replace('\0', ' ');
                        loop = title.getPaint().measureText(name + gap);
                        title.setText(name + gap + name);
                        start = SystemClock.uptimeMillis();
                    }
                } else {
                    float speed = 30 * title.getResources().getDisplayMetrics().density / 1000f;   // 30dp per detik
                    int x = (int)(((SystemClock.uptimeMillis() - start) * speed) % loop);
                    fadeRight(title, x);
                    title.scrollTo(x, 0);
                }
                title.postOnAnimation(this);
            }
        };
        title.setTag(scroller);
        title.post(scroller);
    }

    // Pudar hanya di sisi kanan, dan hanya kalau namanya lebih panjang dari tempatnya
    private static void fadeRight(TextView title, int scrollX) {
        int space = title.getWidth() - title.getCompoundPaddingLeft() - title.getCompoundPaddingRight();
        if (space <= 0 || title.getPaint().measureText(title.getText().toString()) <= space) return;
        float end = scrollX + space;
        float fade = 16 * title.getResources().getDisplayMetrics().density;
        int color = title.getCurrentTextColor();
        title.getPaint().setShader(new LinearGradient(end - fade, 0, end, 0, color, color & 0x00FFFFFF, Shader.TileMode.CLAMP));
        title.invalidate();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static void setMargins(View view, int left, int top, int right, int bottom) {
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams)view.getLayoutParams();
        lp.setMargins(left, top, right, bottom);
        view.setLayoutParams(lp);
    }

    // Header: portrait = "My Games 5 games" + tombol; landscape = judul seukuran "PC Games" (tanpa jumlah game) + tombol
    private void applyHeaderStyle(boolean land) {
        if (headerRow == null) return;
        headerRow.setPadding(dp(land ? 24 : 16), dp(land ? 10 : 14), dp(land ? 13 : 16), dp(land ? 7 : 10));
        titleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, land ? 16.5f : 17.5f);
        countText.setVisibility(land ? View.GONE : View.VISIBLE);

        int button = dp(land ? 25 : 27);
        int gap = dp(land ? 4 : 8);
        ImageButton[] buttons = {btnSearch, btnSettings};
        int[] pads = {dp(land ? 4.3f : 5), dp(land ? 5 : 6)};   // ikon cari & ikon pengaturan punya ukuran visual berbeda
        for (int i = 0; i < buttons.length; i++) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams)buttons[i].getLayoutParams();
            lp.width = button;
            lp.height = button;
            buttons[i].setLayoutParams(lp);
            buttons[i].setPadding(pads[i], pads[i], pads[i], pads[i]);
        }
        setMargins(btnSettings, gap, 0, 0, 0);
        setMargins(sortLayout, gap, 0, 0, 0);
        ViewGroup.LayoutParams sp = sortLayout.getLayoutParams();
        sp.height = button;
        sortLayout.setLayoutParams(sp);
        sortLayout.setPadding(dp(6), 0, dp(7), 0);
        sortText.setTextSize(TypedValue.COMPLEX_UNIT_SP, land ? 11.9f : 12.2f);
        ViewGroup.LayoutParams ip = sortIcon.getLayoutParams();
        ip.width = dp(land ? 17 : 19);
        ip.height = dp(land ? 17 : 19);
        sortIcon.setLayoutParams(ip);
    }

    private void applyFilter() {
        if (recyclerView == null || getContext() == null) return;
        ArrayList<Shortcut> list = new ArrayList<>();
        for (Shortcut s : allShortcuts) {
            if (query.isEmpty() || displayName(s).toLowerCase().contains(query)
                    || (s.name != null && s.name.toLowerCase().contains(query))) list.add(s);
        }
        Collections.sort(list, comparatorFor(sortMode));
        recyclerView.setAdapter(new ShortcutsAdapter(list));
        countText.setText(getString(R.string.gl_games_count, allShortcuts.size()));
        emptyTextView.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private Comparator<Shortcut> comparatorFor(final int mode) {
        final SharedPreferences p = prefs();
        return (a, b) -> {
            int c;
            switch (mode) {
                case SORT_RECENT_PLAYED:
                    c = Long.compare(p.getLong(PREF_LAST + b.file.getPath(), 0), p.getLong(PREF_LAST + a.file.getPath(), 0));
                    break;
                case SORT_MOST_PLAYED:
                    c = Long.compare(totalPlaytime(b), totalPlaytime(a));
                    break;
                case SORT_RECENT_ADDED:
                    c = Long.compare(b.file.lastModified(), a.file.lastModified());
                    break;
                case SORT_NAME_ZA:
                    return displayName(b).compareToIgnoreCase(displayName(a));
                default:
                    return displayName(a).compareToIgnoreCase(displayName(b));
            }
            return c != 0 ? c : displayName(a).compareToIgnoreCase(displayName(b));
        };
    }

    // Judul resmi (dari katalog / Steam) bila ada, jika tidak pakai nama shortcut
    private static String displayName(Shortcut s) {
        String title = s.getExtra("gameTitle");
        if (title != null && !title.isEmpty()) return title;
        return s.name == null ? "" : s.name;
    }

    private void updateSortLabel() {
        if (sortText != null) sortText.setText(SORT_LABELS[sortMode]);
    }

    private void showSortMenu(View anchor) {
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        for (int i = 0; i < SORT_LABELS.length; i++) menu.getMenu().add(0, i, i, SORT_LABELS[i]);
        menu.setOnMenuItemClickListener(item -> {
            sortMode = item.getItemId();
            prefs().edit().putInt(PREF_SORT, sortMode).apply();
            updateSortLabel();
            applyFilter();
            return true;
        });
        menu.show();
    }

    private void toggleSearch() {
        InputMethodManager imm = (InputMethodManager)requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (searchBox.getVisibility() == View.VISIBLE) {
            searchBox.setText("");
            searchBox.setVisibility(View.GONE);
            if (imm != null) imm.hideSoftInputFromWindow(searchBox.getWindowToken(), 0);
        } else {
            searchBox.setVisibility(View.VISIBLE);
            searchBox.requestFocus();
            if (imm != null) imm.showSoftInput(searchBox, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void openSettings() {
        Activity activity = getActivity();
        if (activity == null) return;
        NavigationView nav = activity.findViewById(R.id.NavigationView);
        if (nav != null) nav.getMenu().performIdentifierAction(R.id.main_menu_settings, 0);
    }

    // ---------------------------------------------------------------
    // Waktu main (data bawaan aplikasi: SharedPreferences "playtime_stats", dalam milidetik)
    // ---------------------------------------------------------------
    private long totalPlaytime(Shortcut shortcut) {
        SharedPreferences stats = requireContext().getSharedPreferences("playtime_stats", Context.MODE_PRIVATE);
        return stats.getLong(shortcut.name + "_playtime", 0);
    }

    // Catat kapan game terakhir dibuka (untuk urutan "Recently Played")
    private void markPlayStart(Shortcut shortcut) {
        prefs().edit().putLong(PREF_LAST + shortcut.file.getPath(), System.currentTimeMillis()).apply();
    }

    private String playTimeText(Shortcut shortcut) {
        long total = totalPlaytime(shortcut);
        if (total <= 0) return getString(R.string.gl_play_never);
        long minutes = total / 60000;
        if (minutes < 1) return getString(R.string.gl_play_less_minute);
        if (minutes < 60) return getString(minutes == 1 ? R.string.gl_play_minute : R.string.gl_play_minutes, (int)minutes);
        return getString(R.string.gl_play_hours, (int)(minutes / 60), (int)(minutes % 60));
    }

    // ---------------------------------------------------------------
    // Cover game: ganti lewat menu shortcut (Add cover image / Remove cover image)
    // ---------------------------------------------------------------
    private static final int REQ_PICK_COVER = 7421;
    private Shortcut coverTarget;

    private void pickCover(Shortcut shortcut) {
        coverTarget = shortcut;
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("image/*");
        startActivityForResult(Intent.createChooser(intent, getString(R.string.gl_add_cover)), REQ_PICK_COVER);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_COVER || resultCode != Activity.RESULT_OK) return;
        if (data == null || data.getData() == null || coverTarget == null) return;

        final Shortcut target = coverTarget;
        final Uri uri = data.getData();
        final Context appContext = requireContext().getApplicationContext();
        coverTarget = null;

        // Decode + simpan di thread terpisah supaya UI tidak macet
        new Thread(() -> {
            boolean ok = false;
            try {
                Bitmap bitmap = decodeScaled(appContext, uri, 640);
                if (bitmap != null) {
                    target.saveCustomCoverArt(bitmap);
                    target.putExtra("coverSource", "user");
                    target.saveData();
                    ok = target.getCoverArt() != null;
                }
            }
            catch (Exception e) {
                Log.e("ShortcutsFragment", "Failed to set cover image", e);
            }

            final boolean success = ok;
            Activity activity = getActivity();
            if (activity != null) activity.runOnUiThread(() -> {
                if (!isAdded()) return;
                Toast.makeText(activity, success ? R.string.gl_cover_saved : R.string.gl_cover_failed, Toast.LENGTH_SHORT).show();
                loadShortcutsList();
            });
        }).start();
    }

    // Sisi terpanjang dibatasi (mis. 640px) supaya memori tidak boros saat banyak game
    private static Bitmap decodeScaled(Context context, Uri uri, int maxSide) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        int side = Math.max(bounds.outWidth, bounds.outHeight);
        int sample = 1;
        while (side / (sample * 2) >= maxSide) sample *= 2;

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        Bitmap bitmap;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            bitmap = BitmapFactory.decodeStream(in, null, opts);
        }
        if (bitmap == null) return null;

        int max = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (max > maxSide) {
            float f = (float)maxSide / max;
            bitmap = Bitmap.createScaledBitmap(bitmap, Math.round(bitmap.getWidth() * f), Math.round(bitmap.getHeight() * f), true);
        }
        return bitmap;
    }

    private static class GridSpacing extends RecyclerView.ItemDecoration {
        private final int space;

        GridSpacing(int space) {
            this.space = space;
        }

        @Override
        public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
            outRect.set(space, space, space, space);
        }
    }

    private class ShortcutsAdapter extends RecyclerView.Adapter<ShortcutsAdapter.ViewHolder> {
        private final List<Shortcut> data;

        private class ViewHolder extends RecyclerView.ViewHolder {
            private final ImageButton menuButton;
            private final ImageView imageView;
            private final TextView title;
            private final TextView subtitle;
            private final View innerArea;
            private Shortcut shortcut;

            private ViewHolder(View view) {
                super(view);
                this.imageView = view.findViewById(R.id.ImageView);
                this.title = view.findViewById(R.id.TVTitle);
                this.subtitle = view.findViewById(R.id.TVSubtitle);
                this.menuButton = view.findViewById(R.id.BTMenu);
                this.innerArea = view.findViewById(R.id.LLInnerArea);
            }
        }

        public ShortcutsAdapter(List<Shortcut> data) {
            this.data = data;
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new ViewHolder(LayoutInflater.from(parent.getContext()).inflate(R.layout.shortcut_list_item, parent, false));
        }

        @Override
        public void onViewRecycled(@NonNull ViewHolder holder) {
            holder.menuButton.setOnClickListener(null);
            holder.innerArea.setOnClickListener(null);
            holder.innerArea.setOnTouchListener(null);
            holder.title.setTag(null);
            holder.shortcut = null;
            super.onViewRecycled(holder);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            final Shortcut item = data.get(position);
            Bitmap cover = item.getCoverArt();
            if (cover != null) {
                // Cover penuh (tanpa padding), dipotong rapi mengisi kotak
                holder.imageView.setPadding(0, 0, 0, 0);
                holder.imageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
                holder.imageView.setImageBitmap(cover);
            }
            else {
                // Tidak ada cover: ikon exe di tengah kotak gelap
                int pad = dp(20);
                holder.imageView.setPadding(pad, pad, pad, pad);
                holder.imageView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                if (item.icon != null) holder.imageView.setImageBitmap(item.icon);
                else holder.imageView.setImageDrawable(null);
            }
            holder.title.setText(displayName(item));
            holder.shortcut = item;
            applyMarquee(holder.title, displayName(item), item.file.getPath().equals(selectedPath));
            boolean land = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            setMargins(holder.title, dp(8), dp(land ? 8 : 6), dp(4), 0);
            setMargins(holder.subtitle, dp(8), dp(land ? 6 : 1), dp(4), dp(land ? 6 : 1));
            holder.subtitle.setText(playTimeText(item));
            holder.menuButton.setOnClickListener((v) -> showListItemMenu(v, item));
            holder.innerArea.setOnClickListener((v) -> runFromShortcut(item));

            // Begitu kartu disentuh, judulnya langsung berjalan, kartu lain berhenti
            holder.innerArea.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) selectGame(item);
                return false;   // klik (jalankan game) tetap diproses seperti biasa
            });
        }

        private void selectGame(Shortcut shortcut) {
            String path = shortcut.file.getPath();
            if (path.equals(selectedPath)) return;
            String oldPath = selectedPath;
            selectedPath = path;
            prefs().edit().putString(PREF_MARQUEE, path).apply();

            // Perbarui kartu yang sedang terlihat: yang lama berhenti, yang baru mulai berjalan
            for (int i = 0; i < recyclerView.getChildCount(); i++) {
                RecyclerView.ViewHolder vh = recyclerView.getChildViewHolder(recyclerView.getChildAt(i));
                if (vh instanceof ViewHolder) {
                    ViewHolder holder = (ViewHolder)vh;
                    String cardPath = holder.shortcut != null ? holder.shortcut.file.getPath() : null;
                    // hanya kartu lama dan kartu baru yang diproses, yang lain dibiarkan
                    if (cardPath != null && (cardPath.equals(path) || cardPath.equals(oldPath))) applyMarquee(holder.title, displayName(holder.shortcut), holder.shortcut.file.getPath().equals(selectedPath));
                }
            }
        }

        @Override
        public final int getItemCount() {
            return data.size();
        }

        private void showListItemMenu(View anchorView, final Shortcut shortcut) {
            final Context context = getContext();
            PopupMenu listItemMenu = new PopupMenu(context, anchorView);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) listItemMenu.setForceShowIcon(true);

            listItemMenu.inflate(R.menu.shortcut_popup_menu);
            listItemMenu.getMenu().findItem(R.id.shortcut_remove_cover).setVisible(shortcut.getCoverArt() != null);
            listItemMenu.setOnMenuItemClickListener((menuItem) -> {
                int itemId = menuItem.getItemId();
                if (itemId == R.id.shortcut_settings) {
                    (new ShortcutSettingsDialog(ShortcutsFragment.this, shortcut)).show();
                }
                else if (itemId == R.id.shortcut_remove) {
                    ContentDialog.confirm(context, R.string.do_you_want_to_remove_this_shortcut, () -> {
                        boolean fileDeleted = shortcut.file.delete();
                        File lnkFile = new File(shortcut.file.getPath().substring(0, shortcut.file.getPath().lastIndexOf(".")) + ".lnk");
                        if (lnkFile.exists()) {
                            lnkFile.delete();
                        }

                        if (fileDeleted) {
                            disableShortcutOnScreen(requireContext(), shortcut);
                            loadShortcutsList();
                            Toast.makeText(context, "Shortcut removed successfully.", Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(context, "Failed to remove the shortcut. Please try again.", Toast.LENGTH_SHORT).show();
                        }
                    });
                }
                else if (itemId == R.id.shortcut_clone_to_container) {
                    // Use the ContainerManager to get the list of containers
                    ContainerManager containerManager = new ContainerManager(context);
                    ArrayList<Container> containers = containerManager.getContainers();

                    // Show a container selection dialog
                    showContainerSelectionDialog(containers, new OnContainerSelectedListener() {
                        @Override
                        public void onContainerSelected(Container selectedContainer) {
                            // Use the selected container to clone the shortcut
                            if (shortcut.cloneToContainer(selectedContainer)) {
                                Toast.makeText(context, "Shortcut cloned successfully.", Toast.LENGTH_SHORT).show();
                                loadShortcutsList(); // Reload the shortcuts to show the cloned one
                            } else {
                                Toast.makeText(context, "Failed to clone shortcut.", Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                }
                else if (itemId == R.id.shortcut_add_cover) {
                    pickCover(shortcut);
                }
                else if (itemId == R.id.shortcut_remove_cover) {
                    shortcut.removeCustomCoverArt();
                    loadShortcutsList();
                }
                else if (itemId == R.id.shortcut_add_to_home_screen) {
                    if (shortcut.getExtra("uuid").equals(""))
                        shortcut.genUUID();
                    addShortcutToScreen(shortcut);
                }
                else if (itemId == R.id.shortcut_export) {
                    exportShortcut(shortcut);
                }
                else if (itemId == R.id.shortcut_properties) {
                    showShortcutProperties(shortcut);
                }
                return true;
            });
            listItemMenu.show();
        }


        // Define the listener interface for selecting a container
        public interface OnContainerSelectedListener {
            void onContainerSelected(Container container);
        }

        private void showContainerSelectionDialog(ArrayList<Container> containers, OnContainerSelectedListener listener) {
            // Create an AlertDialog to show the list of containers
            AlertDialog.Builder builder = new AlertDialog.Builder(getContext());
            builder.setTitle("Select a container");

            // Create an array of container names to display
            String[] containerNames = new String[containers.size()];
            for (int i = 0; i < containers.size(); i++) {
                containerNames[i] = containers.get(i).getName();
            }

            // Set up the list in the dialog
            builder.setItems(containerNames, (dialog, which) -> {
                // Call the listener when a container is selected
                listener.onContainerSelected(containers.get(which));
            });

            // Show the dialog
            builder.show();
        }

        private void runFromShortcut(Shortcut shortcut) {
            Activity activity = getActivity();
            markPlayStart(shortcut);

            if (!XrActivity.isEnabled(getContext())) {
                Intent intent = new Intent(activity, XServerDisplayActivity.class);
                intent.putExtra("container_id", shortcut.container.id);
                intent.putExtra("shortcut_path", shortcut.file.getPath());
                intent.putExtra("shortcut_name", shortcut.name); // Add this line to pass the shortcut name
                // Check if the shortcut has the disableXinput value; if not, default to false.
                String disableXinputValue = shortcut.getExtra("disableXinput", "0"); // Get value from shortcut or use "0" (false) by default
                intent.putExtra("disableXinput", disableXinputValue); // Use the actual value from the shortcut
                activity.startActivity(intent);
            }
            else XrActivity.openIntent(activity, shortcut.container.id, shortcut.file.getPath());
        }

        private void exportShortcut(Shortcut shortcut) {
            // Check for a custom frontend export path in shared preferences
            SharedPreferences sharedPreferences = PreferenceManager.getDefaultSharedPreferences(getContext());
            String uriString = sharedPreferences.getString("shortcuts_export_path_uri", null);

            File shortcutsDir;

            if (uriString != null) {
                // If custom URI is set, use it
                Uri folderUri = Uri.parse(uriString);
                DocumentFile pickedDir = DocumentFile.fromTreeUri(getContext(), folderUri);

                if (pickedDir == null || !pickedDir.canWrite()) {
                    Toast.makeText(getContext(), "Cannot write to the selected folder", Toast.LENGTH_SHORT).show();
                    return;
                }

                shortcutsDir = new File(FileUtils.getFilePathFromUri(getContext(), folderUri));
            } else {
                shortcutsDir = new File(SettingsFragment.DEFAULT_SHORTCUT_EXPORT_PATH);
            }

            if (!shortcutsDir.exists() && !shortcutsDir.mkdirs()) {
                Toast.makeText(getContext(), "Failed to create default directory", Toast.LENGTH_SHORT).show();
                return;
            }

            File exportFile = new File(shortcutsDir, shortcut.file.getName());

            boolean fileExists = exportFile.exists();
            boolean containerIdFound = false;

            try {
                List<String> lines = new ArrayList<>();

                try (BufferedReader reader = new BufferedReader(new FileReader(shortcut.file))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("container_id:")) {
                            lines.add("container_id:" + shortcut.container.id);
                            containerIdFound = true;
                        } else {
                            lines.add(line);
                        }
                    }
                }

                if (!containerIdFound) {
                    lines.add("container_id:" + shortcut.container.id);
                }

                try (FileWriter writer = new FileWriter(exportFile, false)) {
                    for (String line : lines) {
                        writer.write(line + "\n");
                    }
                    writer.flush();
                }

                Log.d("ShortcutsFragment", "Shortcut exported successfully to " + exportFile.getPath());

                // Determine the toast message
                String message;
                if (fileExists) {
                    message = "Shortcut Updated at " + exportFile.getPath();
                } else {
                    message = "Shortcut Exported to " + exportFile.getPath();
                }

                // Show a toast message to the user
                Toast.makeText(getContext(), message, Toast.LENGTH_LONG).show();

            } catch (IOException e) {
                Log.e("ShortcutsFragment", "Failed to export shortcut", e);
                Toast.makeText(getContext(), "Failed to export shortcut", Toast.LENGTH_LONG).show();
            }
        }

        private void showShortcutProperties(Shortcut shortcut) {
            SharedPreferences playtimePrefs = getContext().getSharedPreferences("playtime_stats", Context.MODE_PRIVATE);

            String playtimeKey = shortcut.name + "_playtime";
            String playCountKey = shortcut.name + "_play_count";

            long totalPlaytime = playtimePrefs.getLong(playtimeKey, 0);
            int playCount = playtimePrefs.getInt(playCountKey, 0);

            // Convert playtime to human-readable format
            long seconds = (totalPlaytime / 1000) % 60;
            long minutes = (totalPlaytime / (1000 * 60)) % 60;
            long hours = (totalPlaytime / (1000 * 60 * 60)) % 24;
            long days = (totalPlaytime / (1000 * 60 * 60 * 24));

            String playtimeFormatted = String.format("%dd %02dh %02dm %02ds", days, hours, minutes, seconds);

            // Create the properties dialog
            ContentDialog dialog = new ContentDialog(getContext(), R.layout.shortcut_properties_dialog);
            dialog.setTitle("Properties");

            TextView playCountTextView = dialog.findViewById(R.id.play_count);
            TextView playtimeTextView = dialog.findViewById(R.id.playtime);

            playCountTextView.setText("Number of times played: " + playCount);
            playtimeTextView.setText("Playtime: " + playtimeFormatted);

            Button resetPropertiesButton = dialog.findViewById(R.id.reset_properties);

            resetPropertiesButton.setOnClickListener(v -> {
                playtimePrefs.edit().remove(playtimeKey).remove(playCountKey).apply();
                Toast.makeText(getContext(), "Properties reset successfully.", Toast.LENGTH_SHORT).show();
                dialog.dismiss();
            });

            dialog.show();
        }




    }

    private ShortcutInfo buildScreenShortCut(String shortLabel, String longLabel, int containerId, String shortcutPath, Icon icon, String uuid) {
        Intent intent = new Intent(getActivity(), XServerDisplayActivity.class);
        intent.setAction(Intent.ACTION_VIEW);
        intent.putExtra("container_id", containerId);
        intent.putExtra("shortcut_path", shortcutPath);

        return new ShortcutInfo.Builder(getActivity(), uuid)
                .setShortLabel(shortLabel)
                .setLongLabel(longLabel)
                .setIcon(icon)
                .setIntent(intent)
                .build();
    }

    private void addShortcutToScreen(Shortcut shortcut) {
        ShortcutManager shortcutManager = getSystemService(requireContext(), ShortcutManager.class);
        if (shortcutManager != null && shortcutManager.isRequestPinShortcutSupported())
            shortcutManager.requestPinShortcut(buildScreenShortCut(shortcut.name, shortcut.name, shortcut.container.id,
                    shortcut.file.getPath(), Icon.createWithBitmap(shortcut.icon), shortcut.getExtra("uuid")), null);
    }

    public static void disableShortcutOnScreen(Context context, Shortcut shortcut) {
        ShortcutManager shortcutManager = getSystemService(context, ShortcutManager.class);
        try {
            shortcutManager.disableShortcuts(Collections.singletonList(shortcut.getExtra("uuid")),
                    context.getString(R.string.shortcut_not_available));
        } catch (Exception e) {}
    }

    public void updateShortcutOnScreen(String shortLabel, String longLabel, int containerId, String shortcutPath, Icon icon, String uuid) {
        ShortcutManager shortcutManager = getSystemService(requireContext(), ShortcutManager.class);
        try {
            for (ShortcutInfo shortcutInfo : shortcutManager.getPinnedShortcuts()) {
                if (shortcutInfo.getId().equals(uuid)) {
                    shortcutManager.updateShortcuts(Collections.singletonList(
                            buildScreenShortCut(shortLabel, longLabel, containerId, shortcutPath, icon, uuid)));
                    break;
                }
            }
        } catch (Exception e) {}
    }
}
