package io.github.finfantacrecomp;

import android.os.Bundle;
import android.view.ViewGroup;

import org.libsdl.app.SDLActivity;

/**
 * Hosts the PSXRecomp runtime (libmain.so). Runs in the ":game" process; the
 * process exits with the game so the next session starts with fresh native
 * state.
 */
public class GameActivity extends SDLActivity {
    static final String EXTRA_TOUCH_CONTROLS = "touch_controls";

    private TouchControlsView touchControls;

    @Override
    protected String[] getLibraries() {
        // SDL3 is linked statically into libmain.so.
        return new String[] {"main"};
    }

    @Override
    protected String[] getArguments() {
        return new String[] {"--data-dir", AppPaths.dataDir(this).getAbsolutePath()};
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (mBrokenLibraries || mLayout == null) return;
        if (getIntent().getBooleanExtra(EXTRA_TOUCH_CONTROLS, true)) {
            touchControls = new TouchControlsView(this);
            mLayout.addView(touchControls, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus && touchControls != null) touchControls.releaseAll();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (isFinishing()) {
            // Native globals cannot be re-initialized in this process.
            System.exit(0);
        }
    }
}
