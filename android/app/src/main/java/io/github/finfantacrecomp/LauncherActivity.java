package io.github.finfantacrecomp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * First screen: installs the packaged runtime data, imports the player's disc,
 * exposes the options the desktop launcher offers that matter on a phone, and
 * starts {@link GameActivity}.
 */
public class LauncherActivity extends Activity {
    private static final int REQUEST_DISC = 1;
    private static final String PREFS = "launcher";
    private static final String KEY_TOUCH = "touch_controls";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private TextView runtimeStatus;
    private TextView discStatus;
    private ProgressBar progress;
    private Button importButton;
    private Button playButton;
    private Switch widescreen;
    private Switch touch;
    private boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        refresh();
        if (!RuntimeInstaller.isCurrent(this)) installRuntime();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    private View buildUi() {
        int pad = dp(20);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(pad, pad, pad, pad);

        TextView title = text(getString(R.string.app_name), 24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        column.addView(title);
        column.addView(text("Unofficial PSXRecomp build for the USA release (SCUS-94221). "
                + "Not affiliated with or endorsed by Square Enix or Sony Interactive "
                + "Entertainment.", 13));

        runtimeStatus = text("", 15);
        runtimeStatus.setPadding(0, dp(16), 0, 0);
        column.addView(runtimeStatus);

        discStatus = text("", 15);
        discStatus.setPadding(0, dp(8), 0, 0);
        column.addView(discStatus);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setVisibility(View.GONE);
        column.addView(progress);

        importButton = new Button(this);
        importButton.setText("Import disc (select the .cue and .bin)");
        importButton.setOnClickListener(v -> pickDisc());
        column.addView(importButton);

        widescreen = new Switch(this);
        widescreen.setText("16:9 3D View (experimental)");
        widescreen.setPadding(0, dp(12), 0, dp(4));
        widescreen.setOnCheckedChangeListener((b, checked) -> {
            if (checked == ModState.isWidescreenEnabled(this)) return;
            try {
                ModState.setWidescreenEnabled(this, checked);
            } catch (IOException e) {
                showError("Could not save the 16:9 setting: " + e.getMessage());
            }
        });
        column.addView(widescreen);

        touch = new Switch(this);
        touch.setText("On-screen controls");
        touch.setPadding(0, dp(4), 0, dp(12));
        touch.setOnCheckedChangeListener((b, checked) ->
                prefs().edit().putBoolean(KEY_TOUCH, checked).apply());
        column.addView(touch);

        playButton = new Button(this);
        playButton.setText("Play");
        playButton.setOnClickListener(v -> play());
        column.addView(playButton);

        TextView notes = text("FFT confirms with Circle. A connected controller is used "
                + "automatically; a keyboard uses the desktop layout (WASD, J/K/U/I, Q/E, "
                + "1/3, Enter, Backspace). Memory cards are stored in\n"
                + AppPaths.savesDir(this).getAbsolutePath() + "\n\n"
                + "This app contains code generated from your own disc. Keep it on your "
                + "own devices and do not share the APK.", 13);
        notes.setPadding(0, dp(16), 0, 0);
        column.addView(notes);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(column);
        return scroll;
    }

    private void refresh() {
        boolean runtimeReady = RuntimeInstaller.isCurrent(this);
        boolean discReady = DiscImporter.isImported(this);
        runtimeStatus.setText(runtimeReady ? "Runtime files: installed" : "Runtime files: installing…");
        if (!busy) {
            discStatus.setText(discReady
                    ? "Disc: imported (" + AppPaths.discDir(this).getAbsolutePath() + ")"
                    : "Disc: not imported. Select your Final Fantasy Tactics (USA) .cue and .bin.");
        }
        importButton.setEnabled(runtimeReady && !busy);
        playButton.setEnabled(runtimeReady && discReady && !busy);
        widescreen.setEnabled(runtimeReady && !busy);
        widescreen.setChecked(ModState.isWidescreenEnabled(this));
        touch.setChecked(prefs().getBoolean(KEY_TOUCH, true));
    }

    private void installRuntime() {
        busy = true;
        refresh();
        worker.execute(() -> {
            String error = null;
            try {
                RuntimeInstaller.install(this);
            } catch (IOException e) {
                error = e.getMessage();
            }
            final String failure = error;
            main.post(() -> {
                busy = false;
                refresh();
                if (failure != null) showError("Could not install the runtime files: " + failure);
            });
        });
    }

    private void pickDisc() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQUEST_DISC);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_DISC || resultCode != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        importDisc(uris);
    }

    private void importDisc(List<Uri> uris) {
        busy = true;
        progress.setProgress(0);
        progress.setVisibility(View.VISIBLE);
        discStatus.setText("Disc: reading selection…");
        refresh();
        worker.execute(() -> {
            String message;
            boolean ok;
            try {
                List<DiscImporter.Selected> selection = new ArrayList<>();
                for (Uri uri : uris) selection.add(DiscImporter.describe(getContentResolver(), uri));
                message = DiscImporter.importDisc(this, selection, (label, done, total) ->
                        main.post(() -> {
                            if (total > 0) {
                                progress.setMax(1000);
                                progress.setProgress((int) (done * 1000 / total));
                            }
                            discStatus.setText(String.format(Locale.ROOT,
                                    "Disc: copying and verifying %s (%d / %d MiB)…",
                                    label, done >> 20, Math.max(total, 0) >> 20));
                        }));
                ok = true;
            } catch (IOException | RuntimeException e) {
                message = e.getMessage() != null ? e.getMessage() : e.toString();
                ok = false;
            }
            final String result = message;
            final boolean success = ok;
            main.post(() -> {
                busy = false;
                progress.setVisibility(View.GONE);
                refresh();
                if (success) {
                    discStatus.setText("Disc: imported. " + result);
                } else {
                    showError(result);
                }
            });
        });
    }

    private void play() {
        Intent intent = new Intent(this, GameActivity.class);
        intent.putExtra(GameActivity.EXTRA_TOUCH_CONTROLS, prefs().getBoolean(KEY_TOUCH, true));
        startActivity(intent);
    }

    private void showError(String message) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.app_name)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private TextView text(String value, int sp) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setGravity(Gravity.START);
        return view;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics());
    }
}
