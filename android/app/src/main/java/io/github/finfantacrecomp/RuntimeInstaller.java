package io.github.finfantacrecomp;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Installs the runtime data packaged under assets/runtime (game.toml,
 * OpenBIOS, the bundled mod catalog, icons, controller mappings) into the data
 * directory. Runs again whenever the APK is reinstalled or updated.
 *
 * Player-owned files are never replaced: saves/, disc/, settings.toml,
 * mods/state.toml, mods/installed/ and an existing keybinds.ini.
 */
final class RuntimeInstaller {
    private static final String ASSET_ROOT = "runtime";
    private static final String PREFS = "runtime";
    private static final String KEY_STAMP = "installed_stamp";
    /** Replaced wholesale on every install: build output, not player data. */
    private static final String[] OWNED_DIRS = {"bios", "mods/bundled", "assets"};
    /** Installed once; afterwards the player's copy wins. */
    private static final String[] PRESERVED_FILES = {"keybinds.ini"};

    private RuntimeInstaller() {}

    static boolean isCurrent(Context context) {
        return stamp(context).equals(prefs(context).getString(KEY_STAMP, ""))
                && new File(AppPaths.dataDir(context), "game.toml").isFile();
    }

    static void install(Context context) throws IOException {
        File data = AppPaths.dataDir(context);
        for (String dir : OWNED_DIRS) {
            deleteRecursively(new File(data, dir));
        }
        AssetManager assets = context.getAssets();
        String[] top = assets.list(ASSET_ROOT);
        if (top == null || top.length == 0) {
            throw new IOException("This APK does not contain runtime data (assets/runtime).");
        }
        copyTree(assets, ASSET_ROOT, data, "");
        new File(data, AppPaths.SAVES_DIR).mkdirs();
        prefs(context).edit().putString(KEY_STAMP, stamp(context)).apply();
    }

    private static void copyTree(AssetManager assets, String assetPath, File data,
                                 String relative) throws IOException {
        String[] children = assets.list(assetPath);
        if (children != null && children.length > 0) {
            File dir = relative.isEmpty() ? data : new File(data, relative);
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new IOException("Cannot create " + dir);
            }
            for (String child : children) {
                copyTree(assets, assetPath + "/" + child, data,
                        relative.isEmpty() ? child : relative + "/" + child);
            }
            return;
        }
        File target = new File(data, relative);
        for (String preserved : PRESERVED_FILES) {
            if (preserved.equals(relative) && target.isFile()) {
                return;
            }
        }
        File temp = new File(target.getPath() + ".tmp");
        try (InputStream in = assets.open(assetPath);
             OutputStream out = new FileOutputStream(temp)) {
            byte[] buffer = new byte[1 << 16];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
        }
        if (target.exists() && !target.delete()) {
            throw new IOException("Cannot replace " + target);
        }
        if (!temp.renameTo(target)) {
            throw new IOException("Cannot write " + target);
        }
    }

    static void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String stamp(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return info.getLongVersionCode() + ":" + info.lastUpdateTime;
        } catch (PackageManager.NameNotFoundException e) {
            return "unknown";
        }
    }
}
