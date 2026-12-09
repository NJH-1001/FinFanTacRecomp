package io.github.finfantacrecomp;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.StatFs;
import android.provider.OpenableColumns;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Copies the player's CUE/BIN dump from a document picker into
 * &lt;data&gt;/disc/, the path game.toml names. The single data track is
 * checked against the digests and sizes in game.toml's [prepare_disc] table
 * while it is copied; a dump that does not match is rejected and removed.
 */
final class DiscImporter {
    interface Progress {
        void onProgress(String label, long done, long total);
    }

    static final class Selected {
        final Uri uri;
        final String name;
        final long size;

        Selected(Uri uri, String name, long size) {
            this.uri = uri;
            this.name = name;
            this.size = size;
        }
    }

    private static final Pattern CUE_FILE =
            Pattern.compile("^\\s*FILE\\s+(?:\"([^\"]+)\"|(\\S+))\\s+(\\S+)\\s*$",
                    Pattern.CASE_INSENSITIVE);

    private DiscImporter() {}

    static Selected describe(ContentResolver resolver, Uri uri) {
        String name = uri.getLastPathSegment();
        long size = -1;
        try (Cursor c = resolver.query(uri, new String[] {
                OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                if (!c.isNull(0)) name = c.getString(0);
                if (!c.isNull(1)) size = c.getLong(1);
            }
        }
        return new Selected(uri, name == null ? "" : name, size);
    }

    /** Returns a short success summary; throws with a player-facing message. */
    static String importDisc(Context context, List<Selected> selection, Progress progress)
            throws IOException {
        ContentResolver resolver = context.getContentResolver();
        Selected cue = null;
        List<Selected> others = new ArrayList<>();
        for (Selected s : selection) {
            if (s.name.toLowerCase(Locale.ROOT).endsWith(".cue")) {
                if (cue != null) throw new IOException("Select only one .cue file.");
                cue = s;
            } else {
                others.add(s);
            }
        }
        if (cue == null) {
            throw new IOException("Select the .cue file together with its .bin file.");
        }

        byte[] cueBytes = readSmall(resolver, cue.uri, 64 * 1024);
        String cueText = new String(cueBytes, StandardCharsets.UTF_8);
        List<String> referenced = new ArrayList<>();
        for (String line : cueText.split("\\r?\\n")) {
            Matcher m = CUE_FILE.matcher(line);
            if (m.matches()) {
                String file = m.group(1) != null ? m.group(1) : m.group(2);
                referenced.add(baseName(file));
            }
        }
        if (referenced.size() != 1) {
            throw new IOException("The supported USA dump has exactly one BIN file; this CUE references "
                    + referenced.size() + ".");
        }
        String binName = referenced.get(0);
        if (binName.isEmpty() || binName.startsWith(".")) {
            throw new IOException("The CUE file names an invalid BIN file.");
        }
        Selected bin = null;
        for (Selected s : others) {
            if (s.name.equalsIgnoreCase(binName)) bin = s;
        }
        if (bin == null && others.size() == 1) {
            bin = others.get(0);   // renamed BIN: copy it under the CUE's name
        }
        if (bin == null) {
            throw new IOException("Also select \"" + binName + "\", the BIN file this CUE uses.");
        }

        Expectations expected = Expectations.load(new File(AppPaths.dataDir(context), "game.toml"));
        if (bin.size >= 0 && !expected.sizes.isEmpty() && !expected.sizes.contains(bin.size)) {
            throw new IOException("This BIN is " + bin.size + " bytes; the supported USA disc "
                    + "(SCUS-94221) is " + expected.sizes.iterator().next() + " bytes.");
        }

        File discDir = AppPaths.discDir(context);
        File staging = new File(AppPaths.dataDir(context), "disc.importing");
        RuntimeInstaller.deleteRecursively(staging);
        if (!staging.mkdirs()) throw new IOException("Cannot create " + staging);
        long need = bin.size > 0 ? bin.size : 0;
        long free = new StatFs(staging.getPath()).getAvailableBytes();
        if (need > 0 && free < need + (64L << 20)) {
            RuntimeInstaller.deleteRecursively(staging);
            throw new IOException("Not enough free storage: the disc needs "
                    + (need >> 20) + " MiB and " + (free >> 20) + " MiB are free.");
        }

        try {
            String md5 = copyWithDigest(resolver, bin.uri, new File(staging, binName),
                    bin.size, progress);
            if (!expected.md5.isEmpty() && !expected.md5.contains(md5)) {
                throw new IOException("This BIN does not match the supported Final Fantasy "
                        + "Tactics (USA) dump (MD5 " + md5 + ").");
            }
            try (OutputStream out = new FileOutputStream(new File(staging, AppPaths.DISC_CUE))) {
                out.write(cueBytes);
            }
            RuntimeInstaller.deleteRecursively(discDir);
            if (!staging.renameTo(discDir)) {
                throw new IOException("Cannot move the imported disc into " + discDir);
            }
            return binName + " verified (MD5 " + md5 + ")";
        } finally {
            RuntimeInstaller.deleteRecursively(staging);
        }
    }

    static boolean isImported(Context context) {
        File cue = AppPaths.discCue(context);
        if (!cue.isFile()) return false;
        try {
            for (String line : Files.readAllLines(cue.toPath(), StandardCharsets.UTF_8)) {
                Matcher m = CUE_FILE.matcher(line);
                if (m.matches()) {
                    String file = m.group(1) != null ? m.group(1) : m.group(2);
                    return new File(cue.getParentFile(), baseName(file)).isFile();
                }
            }
        } catch (IOException ignored) {
            return false;
        }
        return false;
    }

    private static String copyWithDigest(ContentResolver resolver, Uri from, File to,
                                         long total, Progress progress) throws IOException {
        MessageDigest md5;
        try {
            md5 = MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        try (InputStream in = resolver.openInputStream(from);
             OutputStream out = new FileOutputStream(to)) {
            if (in == null) throw new IOException("Cannot open " + from);
            byte[] buffer = new byte[1 << 20];
            long done = 0;
            long lastReport = 0;
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                md5.update(buffer, 0, n);
                done += n;
                if (progress != null && done - lastReport >= (8L << 20)) {
                    lastReport = done;
                    progress.onProgress(to.getName(), done, total);
                }
            }
            if (progress != null) progress.onProgress(to.getName(), done, total);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : md5.digest()) hex.append(String.format(Locale.ROOT, "%02x", b));
        return hex.toString();
    }

    private static byte[] readSmall(ContentResolver resolver, Uri uri, int limit) throws IOException {
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) throw new IOException("Cannot open " + uri);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                if (out.size() > limit) throw new IOException("That .cue file is too large.");
            }
            return out.toByteArray();
        }
    }

    private static String baseName(String path) {
        String p = path.replace('\\', '/');
        int slash = p.lastIndexOf('/');
        return slash >= 0 ? p.substring(slash + 1) : p;
    }

    /** known_sizes / known_md5 from game.toml [prepare_disc]. */
    static final class Expectations {
        final Set<Long> sizes = new HashSet<>();
        final Set<String> md5 = new HashSet<>();

        static Expectations load(File gameToml) {
            Expectations e = new Expectations();
            String text;
            try {
                text = new String(Files.readAllBytes(gameToml.toPath()), StandardCharsets.UTF_8);
            } catch (IOException ex) {
                return e;
            }
            Matcher sizes = Pattern.compile("(?m)^known_sizes\\s*=\\s*\\[([^\\]]*)\\]").matcher(text);
            if (sizes.find()) {
                for (String v : sizes.group(1).split(",")) {
                    v = v.trim();
                    if (!v.isEmpty()) e.sizes.add(Long.parseLong(v));
                }
            }
            Matcher md5 = Pattern.compile("(?ms)^known_md5\\s*=\\s*\\[([^\\]]*)\\]").matcher(text);
            if (md5.find()) {
                Matcher q = Pattern.compile("\"([0-9a-fA-F]{32})\"").matcher(md5.group(1));
                while (q.find()) e.md5.add(q.group(1).toLowerCase(Locale.ROOT));
            }
            return e;
        }
    }
}
