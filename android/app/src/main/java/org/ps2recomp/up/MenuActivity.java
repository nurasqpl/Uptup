package org.ps2recomp.up;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.res.AssetManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * The first screen of the app. The player picks the game's disc image (an ISO file) once; the app copies it into its own
 * folder on the phone (getExternalFilesDir(null), where the game reads it). The game folder (entries.txt, overlays, programs,
 * vu0, vu1) comes inside the APK and is put on the phone at the first start, so nothing has to be copied by hand.
 * Then the game (SDLActivity, libmain.so) starts.
 */
public class MenuActivity extends Activity {
    private static final int REQUEST_DISC = 1;
    private static final String DISC_NAME = "disc.iso";
    private static final String GAME_NAME = "game";
    private static final String BUNDLE_FILE = "bundle_id.txt";
    // ISO 9660: the primary volume descriptor is at sector 16 (2048 bytes each); its identifier "CD001" is one byte in.
    private static final long PVD_OFFSET = 16L * 2048L;
    private static final byte[] ISO_ID = "CD001".getBytes(StandardCharsets.US_ASCII);

    private final Handler ui = new Handler(Looper.getMainLooper());
    private File dataDir;
    private TextView status;
    private ProgressBar progress;
    private Button choose;
    private Button start;
    private boolean working;
    private boolean gameReady;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(24);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("PS2 Up");
        title.setTextSize(26);
        title.setGravity(Gravity.CENTER_HORIZONTAL);

        status = new TextView(this);
        status.setTextSize(16);
        status.setPadding(0, dp(16), 0, dp(16));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        progress.setVisibility(View.GONE);

        choose = new Button(this);
        choose.setText("Выбрать ISO-файл игры");
        choose.setOnClickListener(v -> chooseDisc());

        start = new Button(this);
        start.setText("Запустить");
        start.setOnClickListener(v -> startGame());

        root.addView(title);
        root.addView(status);
        root.addView(progress);
        root.addView(choose);
        root.addView(start);
        setContentView(root);

        dataDir = getExternalFilesDir(null);
        if (dataDir == null) {
            status.setText("Нет доступа к папке приложения на телефоне.");
            choose.setEnabled(false);
            return;
        }
        setWorking(true, "Подготовка данных игры...");
        new Thread(() -> {
            String error = null;
            try {
                prepareGame();
                gameReady = true;
            } catch (IOException e) {
                error = "Не удалось подготовить данные игры: " + e.getMessage();
            }
            final String failure = error;
            ui.post(() -> {
                setWorking(false, failure);
                updateStatus();
            });
        }).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (dataDir != null && !working) updateStatus();  // back from the game: the disc may have changed
    }

    private void chooseDisc() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQUEST_DISC);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_DISC || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        copyDisc(data.getData());
    }

    // Copies the chosen file into the app's folder, then checks it is an ISO image. A bad file never replaces the old disc.
    private void copyDisc(Uri uri) {
        setWorking(true, "Копирование ISO-файла...");
        long total = sizeOf(uri);
        new Thread(() -> {
            String error = null;
            File part = new File(dataDir, DISC_NAME + ".part");
            try {
                copy(uri, part, total);
                if (!isIsoImage(part)) throw new IOException("выбранный файл не похож на ISO-образ диска");
                File disc = new File(dataDir, DISC_NAME);
                if (disc.exists() && !disc.delete()) throw new IOException("не удалось заменить прежний disc.iso");
                if (!part.renameTo(disc)) throw new IOException("не удалось сохранить disc.iso");
            } catch (IOException e) {
                part.delete();
                error = "ISO-файл не сохранён: " + e.getMessage();
            }
            final String failure = error;
            ui.post(() -> {
                setWorking(false, failure);
                updateStatus();
            });
        }).start();
    }

    private void copy(Uri uri, File target, long total) throws IOException {
        ContentResolver resolver = getContentResolver();
        try (InputStream in = resolver.openInputStream(uri); OutputStream out = new FileOutputStream(target)) {
            if (in == null) throw new IOException("нет доступа к файлу");
            ui.post(() -> progress.setIndeterminate(total <= 0));
            byte[] buffer = new byte[1 << 20];
            long done = 0;
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                done += n;
                if (total > 0) {
                    final int permille = (int) (done * 1000 / total);
                    ui.post(() -> progress.setProgress(permille));
                }
            }
        }
    }

    private long sizeOf(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getLong(0);
        } catch (RuntimeException ignored) {
            // the size is only for the progress bar
        }
        return -1;
    }

    private static boolean isIsoImage(File file) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            if (raf.length() < PVD_OFFSET + 1 + ISO_ID.length) return false;
            raf.seek(PVD_OFFSET + 1);
            byte[] id = new byte[ISO_ID.length];
            raf.readFully(id);
            return Arrays.equals(id, ISO_ID);
        }
    }

    // The game folder is copied from the APK when it is missing or the APK is a new build (its bundle_id.txt differs).
    private void prepareGame() throws IOException {
        AssetManager assets = getAssets();
        String bundle = readAsset(assets, GAME_NAME + "/" + BUNDLE_FILE);
        if (bundle == null) throw new IOException("в приложении нет данных игры");
        File game = new File(dataDir, GAME_NAME);
        if (bundle.equals(readFile(new File(game, BUNDLE_FILE)))) return;
        deleteTree(game);
        copyAssets(assets, GAME_NAME, game);
        if (!new File(game, "entries.txt").isFile()) throw new IOException("в данных игры нет entries.txt");
    }

    private static String readAsset(AssetManager assets, String path) throws IOException {
        try (InputStream in = assets.open(path)) {
            return readAll(in);
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    private static String readFile(File file) {
        if (!file.isFile()) return null;
        try (InputStream in = new java.io.FileInputStream(file)) {
            return readAll(in);
        } catch (IOException e) {
            return null;
        }
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int n;
        while ((n = in.read(buffer)) > 0) bytes.write(buffer, 0, n);
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8).trim();
    }

    private void copyAssets(AssetManager assets, String path, File target) throws IOException {
        String[] children = assets.list(path);
        if (children != null && children.length > 0) {
            if (!target.isDirectory() && !target.mkdirs()) throw new IOException("нет папки " + target.getName());
            for (String child : children) copyAssets(assets, path + "/" + child, new File(target, child));
            return;
        }
        try (InputStream in = assets.open(path); OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[1 << 16];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        } catch (FileNotFoundException e) {
            // an empty folder in the APK: it has no file to open
            if (!target.isDirectory() && !target.mkdirs()) throw e;
        }
    }

    private static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        file.delete();
    }

    private void startGame() {
        if (working || !gameReady || !new File(dataDir, DISC_NAME).isFile()) return;
        startActivity(new Intent(this, org.libsdl.app.SDLActivity.class));
    }

    // Shows the state of the disc and the game, and sets which buttons work. Called on the UI thread only.
    private void updateStatus() {
        File disc = new File(dataDir, DISC_NAME);
        boolean hasDisc = disc.isFile();
        StringBuilder text = new StringBuilder();
        text.append(hasDisc ? "ISO-файл: " + (disc.length() >> 20) + " МБ" : "ISO-файл не выбран. Выберите файл игры (.iso).");
        if (!gameReady) text.append("\nДанные игры не готовы.");
        if (!working) status.setText(text.toString());
        start.setEnabled(!working && gameReady && hasDisc);
        choose.setEnabled(!working);
    }

    // Shows or hides the progress bar and the message; on the UI thread only.
    private void setWorking(boolean busy, String message) {
        working = busy;
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (busy) progress.setProgress(0);
        choose.setEnabled(!busy);
        start.setEnabled(!busy && gameReady && new File(dataDir, DISC_NAME).isFile());
        if (message != null) status.setText(message);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }
}
