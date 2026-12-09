package io.github.finfantacrecomp;

import android.content.Context;

import java.io.File;

/** The single data directory the runtime treats as its executable directory. */
final class AppPaths {
    static final String DISC_DIR = "disc";
    /** Must match [game] disc in game.toml. */
    static final String DISC_CUE = "Final Fantasy Tactics (USA).cue";
    static final String SAVES_DIR = "saves";

    private AppPaths() {}

    /**
     * App-specific external storage when available (reachable over USB for
     * backing up saves), otherwise internal storage. Both the launcher and the
     * game process call this, so they always agree.
     */
    static File dataDir(Context context) {
        File external = context.getExternalFilesDir(null);
        if (external != null && (external.isDirectory() || external.mkdirs())) {
            return external;
        }
        return context.getFilesDir();
    }

    static File discDir(Context context) {
        return new File(dataDir(context), DISC_DIR);
    }

    static File discCue(Context context) {
        return new File(discDir(context), DISC_CUE);
    }

    static File savesDir(Context context) {
        return new File(dataDir(context), SAVES_DIR);
    }
}
