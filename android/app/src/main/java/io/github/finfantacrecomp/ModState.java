package io.github.finfantacrecomp;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads and writes the 16:9 3D View selection in mods/state.toml, the file
 * the desktop launcher's Mods page maintains (format_version 2). Only the
 * widescreen [[feature]] entry is touched; every other selection, including
 * mods installed with tools/known_mods.py, is preserved as written.
 */
final class ModState {
    static final String PACKAGE_ID = "fft.presentation.widescreen";
    static final String FEATURE_ID = "widescreen";

    private static final Pattern FEATURE_HEADER = Pattern.compile("^\\s*\\[\\[feature\\]\\]\\s*$");
    private static final Pattern ANY_HEADER = Pattern.compile("^\\s*\\[.*$");

    private ModState() {}

    private static File stateFile(Context context) {
        return new File(new File(AppPaths.dataDir(context), "mods"), "state.toml");
    }

    static boolean isWidescreenEnabled(Context context) {
        try {
            List<String> lines = read(stateFile(context));
            int[] block = findFeatureBlock(lines);
            if (block == null) return false;
            for (int i = block[0]; i < block[1]; i++) {
                Matcher m = Pattern.compile("^\\s*enabled\\s*=\\s*(true|false)\\s*$")
                        .matcher(lines.get(i));
                if (m.matches()) return "true".equals(m.group(1));
            }
        } catch (IOException ignored) {
            // Missing or unreadable state means the default: disabled.
        }
        return false;
    }

    static void setWidescreenEnabled(Context context, boolean enabled) throws IOException {
        File file = stateFile(context);
        List<String> lines = read(file);
        if (lines.isEmpty()) {
            lines.add("format_version = 2");
        }
        int[] block = findFeatureBlock(lines);
        if (block != null) {
            for (int i = block[1] - 1; i >= block[0]; i--) {
                lines.remove(i);
            }
            insertFeature(lines, block[0], enabled);
        } else {
            lines.add("");
            insertFeature(lines, lines.size(), enabled);
        }
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Cannot create " + parent);
        }
        File temp = new File(file.getPath() + ".tmp");
        try (OutputStream out = new FileOutputStream(temp)) {
            out.write((String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8));
        }
        if (file.exists() && !file.delete()) {
            throw new IOException("Cannot replace " + file);
        }
        if (!temp.renameTo(file)) {
            throw new IOException("Cannot write " + file);
        }
    }

    private static void insertFeature(List<String> lines, int at, boolean enabled) {
        lines.add(at, "[[feature]]");
        lines.add(at + 1, "package_id = \"" + PACKAGE_ID + "\"");
        lines.add(at + 2, "id = \"" + FEATURE_ID + "\"");
        lines.add(at + 3, "enabled = " + (enabled ? "true" : "false"));
    }

    /** [start, end) of the widescreen [[feature]] table, or null. */
    private static int[] findFeatureBlock(List<String> lines) {
        for (int i = 0; i < lines.size(); i++) {
            if (!FEATURE_HEADER.matcher(lines.get(i)).matches()) continue;
            int end = i + 1;
            while (end < lines.size() && !ANY_HEADER.matcher(lines.get(end)).matches()) {
                end++;
            }
            // Keep an attached [feature.values] / [feature.resources] sub-table
            // with its feature.
            while (end < lines.size() && lines.get(end).trim().startsWith("[feature.")) {
                end++;
                while (end < lines.size() && !ANY_HEADER.matcher(lines.get(end)).matches()) {
                    end++;
                }
            }
            boolean pkg = false;
            boolean id = false;
            for (int j = i + 1; j < end; j++) {
                String line = lines.get(j).replace(" ", "");
                if (line.equals("package_id=\"" + PACKAGE_ID + "\"")) pkg = true;
                if (line.equals("id=\"" + FEATURE_ID + "\"")) id = true;
            }
            if (pkg && id) {
                // Trailing blank lines belong to the separator, not the table.
                while (end > i + 1 && lines.get(end - 1).trim().isEmpty()) end--;
                return new int[] {i, end};
            }
        }
        return null;
    }

    private static List<String> read(File file) throws IOException {
        if (!file.isFile()) return new ArrayList<>();
        return new ArrayList<>(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
    }
}
