// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.system.Os;
import android.system.OsConstants;
import android.util.AtomicFile;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final int PICK = 1;
    private static final int CAPACITY = 8;
    private static final int BYTE_CAPACITY = 32 * 1024 * 1024;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private final ArrayList<String> ids = new ArrayList<>();
    private final Map<String, RuntimeCore.Program> programs = new LinkedHashMap<>();
    private ArrayAdapter<String> labels;
    private Spinner selection;
    private EditText save;
    private TextView log;
    private Button pick, samples, run, stopButton, read, write;
    private AtomicBoolean stop;
    private boolean closed;
    private int totalImageBytes;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        column.setPadding(pad, pad, pad, pad);
        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        scroll.addView(column);
        setContentView(scroll);
        TextView info = new TextView(this);
        info.setText("Horizon Native Runtime\n受限解释器 · HNR 样本格式\n"
            + "原生执行、通用 NRO、音频和图形尚不可用\nAndroid API " + Build.VERSION.SDK_INT
            + " · " + String.join(", ", Build.SUPPORTED_ABIS)
            + " · 页字节数 " + Os.sysconf(OsConstants._SC_PAGESIZE));
        column.addView(info);
        labels = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, new ArrayList<>());
        selection = new Spinner(this);
        selection.setAdapter(labels);
        column.addView(selection);
        pick = button(column, "导入 NRO", view -> pickDocument());
        samples = button(column, "添加两个内置样本", view -> submit(this::addSamples));
        run = button(column, "运行所选程序", view -> runSelected());
        stopButton = button(column, "停止", view -> { if (stop != null) stop.set(true); });
        save = new EditText(this);
        save.setHint("所选程序的存档内容");
        save.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(1024)});
        column.addView(save);
        write = button(column, "写入存档", view -> saveSelected(true));
        read = button(column, "读取存档", view -> saveSelected(false));
        log = new TextView(this);
        log.setTextIsSelectable(true);
        column.addView(log);
        submit(this::restore);
    }

    private Button button(LinearLayout column, String label, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(listener);
        column.addView(button);
        return button;
    }

    private void busy(boolean active) {
        pick.setEnabled(!active);
        samples.setEnabled(!active);
        selection.setEnabled(!active);
        boolean selected = !active && !ids.isEmpty();
        run.setEnabled(selected);
        read.setEnabled(selected);
        write.setEnabled(selected);
        stopButton.setEnabled(active && stop != null);
    }

    private interface Work { void run() throws IOException; }

    private void submit(Work task) {
        busy(true);
        WORKER.execute(() -> {
            try { task.run(); }
            catch (RuntimeCore.Fault error) { event("fault", "", error.getMessage()); }
            catch (IOException | RuntimeException error) { event("fault", "", "HOST_IO"); }
            finally {
                runOnUiThread(() -> {
                    if (closed) return;
                    stop = null;
                    busy(false);
                });
            }
        });
    }

    private void event(String kind, String session, String detail) {
        String line = "{\"kind\":" + JSONObject.quote(kind) + ",\"session\":"
            + JSONObject.quote(session) + ",\"detail\":" + JSONObject.quote(detail) + "}";
        runOnUiThread(() -> {
            if (closed) return;
            CharSequence previous = log.length() > 6000 ? "" : log.getText();
            log.setText(previous.toString() + line + "\n");
        });
    }

    private File path(String folder, String filename) throws IOException {
        File directory = new File(getFilesDir(), folder);
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("directory");
        return new File(directory, filename);
    }

    private void register(RuntimeCore.Program program) {
        programs.put(program.id, program);
        totalImageBytes += program.imageSize();
        runOnUiThread(() -> {
            if (closed) return;
            ids.add(program.id);
            labels.add(program.id.substring(0, 16));
        });
    }

    private void restore() throws IOException {
        File directory = path("programs", "unused").getParentFile();
        File[] files = directory.listFiles((dir, name) -> name.matches("[a-f0-9]{64}\\.nro"));
        if (files == null) throw new IOException("catalogue");
        Arrays.sort(files);
        for (File file : files) {
            if (programs.size() == CAPACITY) break;
            try (InputStream input = new AtomicFile(file).openRead()) {
                RuntimeCore.Program program = RuntimeCore.load(input);
                if (!file.getName().equals(program.id + ".nro")) throw new IOException("digest");
                checkCapacity(program);
                register(program);
            } catch (IOException error) { event("fault", "", "CATALOGUE_ENTRY"); }
        }
    }

    private void pickDocument() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(intent, PICK); }
        catch (android.content.ActivityNotFoundException error) { event("fault", "", "NO_DOCUMENT_PICKER"); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null || data.getData() == null) return;
        android.net.Uri uri = data.getData();
        submit(() -> {
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IOException("document");
                install(input);
            }
        });
    }

    private void addSamples() throws IOException {
        for (String name : new String[] {"exit42.nro", "exit7.nro"}) {
            try (InputStream input = getAssets().open(name)) { install(input); }
        }
    }

    private void install(InputStream input) throws IOException {
        RuntimeCore.Program program = RuntimeCore.load(input);
        if (programs.containsKey(program.id)) { event("already_imported", "", program.id); return; }
        checkCapacity(program);
        writeAtomic(path("programs", program.id + ".nro"), program::writeImage);
        register(program);
        event("imported", "", program.id);
    }

    private void checkCapacity(RuntimeCore.Program program) throws RuntimeCore.Fault {
        if (programs.size() >= CAPACITY || totalImageBytes + program.imageSize() > BYTE_CAPACITY) {
            throw new RuntimeCore.Fault("LIBRARY_FULL");
        }
    }

    private String selected() { return ids.get(selection.getSelectedItemPosition()); }

    private void runSelected() {
        String id = selected();
        String session = UUID.randomUUID().toString();
        AtomicBoolean cancellation = new AtomicBoolean();
        stop = cancellation;
        submit(() -> {
            event("running", session, id);
            try {
                int code = programs.get(id).run(cancellation, 100000);
                event("exited", session, Integer.toString(code));
            } catch (RuntimeCore.Fault fault) {
                event("STOPPED".equals(fault.getMessage()) ? "stopped" : "fault", session, fault.getMessage());
            }
        });
    }

    private void saveSelected(boolean writing) {
        String id = selected();
        String text = save.getText().toString();
        submit(() -> {
            File file = path("saves", id + ".txt");
            if (writing) {
                writeAtomic(file, output -> output.write(text.getBytes(StandardCharsets.UTF_8)));
                event("saved", "", id);
                return;
            }
            String value;
            try (FileInputStream input = new AtomicFile(file).openRead()) {
                ByteArrayOutputStream content = new ByteArrayOutputStream();
                byte[] chunk = new byte[512];
                int count;
                while ((count = input.read(chunk)) != -1) {
                    if (content.size() + count > 4096) throw new RuntimeCore.Fault("VFS_QUOTA");
                    content.write(chunk, 0, count);
                }
                value = new String(content.toByteArray(), StandardCharsets.UTF_8);
            } catch (FileNotFoundException error) { throw new RuntimeCore.Fault("VFS_NOT_FOUND"); }
            runOnUiThread(() -> { if (!closed) save.setText(value); });
            event("loaded_save", "", id);
        });
    }

    private interface Write { void write(OutputStream output) throws IOException; }

    private static void writeAtomic(File target, Write writer) throws IOException {
        AtomicFile file = new AtomicFile(target);
        FileOutputStream stream = file.startWrite();
        try { writer.write(stream); file.finishWrite(stream); }
        catch (IOException | RuntimeException error) { file.failWrite(stream); throw error; }
    }

    @Override protected void onDestroy() {
        closed = true;
        if (stop != null) stop.set(true);
        super.onDestroy();
    }
}
