package lt.voicer;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public class MainActivity extends Activity {
    static { System.loadLibrary("voicer"); }
    static native boolean load(String path);
    static native byte[] run(float[] audio);

    TextView status;
    EditText text;
    Button record;
    volatile boolean recording;
    Punct punct;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setPadding(40, 40, 40, 40);
        status = new TextView(this);
        status.setTextSize(18);
        text = new EditText(this);
        text.setGravity(Gravity.TOP);
        text.setHint("Čia atsiras tekstas");
        root.addView(status);
        root.addView(text, new LinearLayout.LayoutParams(-1, 0, 1));
        record = button(root, "● Įrašyti", v -> toggle());
        record.setEnabled(false);
        button(root, "Ištaisyti tekstą", this::fixText);
        button(root, "Kopijuoti", v -> ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                .setPrimaryClip(ClipData.newPlainText("Voicer", text.getText())));
        button(root, "Išvalyti", v -> text.setText(""));
        setContentView(root);
        new Thread(this::prepare).start();
    }

    Button button(LinearLayout root, String label, View.OnClickListener l) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setOnClickListener(l);
        root.addView(btn);
        return btn;
    }

    void say(String s) { runOnUiThread(() -> status.setText(s)); }

    void ready(String s) {
        runOnUiThread(() -> {
            status.setText(s);
            record.setText("● Įrašyti");
            record.setEnabled(true);
        });
    }

    // Modelis atsisiunčiamas tik pirmą kartą
    void prepare() {
        File model = new File(getFilesDir(), "agirdi-q5.bin");
        try {
            if (!model.exists()) {
                File part = new File(getFilesDir(), "model.part");
                HttpURLConnection c = (HttpURLConnection) new URL(getString(R.string.model_url)).openConnection();
                if (c.getResponseCode() != 200) throw new IOException("serveris " + c.getResponseCode());
                long total = c.getContentLengthLong(), done = 0;
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[1 << 16];
                    int n, shown = -1;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        done += n;
                        int mb = (int) (done >> 20);
                        if (mb != shown) say("Siunčiama: " + (shown = mb) + " / " + (total >> 20) + " MB");
                    }
                }
                if (done != total || !part.renameTo(model)) throw new IOException("nebaigta siųsti");
            }
            say("Įkeliamas modelis…");
            if (load(model.getPath())) ready("Paruošta");
            else {
                model.delete();
                say("Modelio įkelti nepavyko. Atidarykite programėlę iš naujo.");
            }
        } catch (Exception e) {
            say("Klaida: " + e.getMessage());
        }
    }

    void fixText(View v) {
        String old = text.getText().toString();
        if (old.trim().isEmpty()) return;
        v.setEnabled(false);
        new Thread(() -> {
            try {
                if (punct == null) punct = new Punct(this);
                String fixed = punct.fix(old);
                runOnUiThread(() -> {
                    // jei tekstas tuo metu pasikeitė, jo neperrašome
                    if (text.getText().toString().equals(old)) text.setText(fixed);
                });
            } catch (Exception e) {
                say("Klaida: " + e.getMessage());
            }
            runOnUiThread(() -> v.setEnabled(true));
        }).start();
    }

    void toggle() {
        if (recording) {
            recording = false;
            record.setEnabled(false);
        } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        } else {
            recording = true;
            record.setText("■ Stabdyti");
            status.setText("Įrašoma…");
            new Thread(this::capture).start();
        }
    }

    void capture() {
        AudioRecord mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, 64000);
        float[] all = new float[16000 * 120]; // iki 2 minučių
        int len = 0;
        mic.startRecording();
        while (recording && len < all.length) {
            int n = mic.read(all, len, Math.min(1600, all.length - len), AudioRecord.READ_BLOCKING);
            if (n <= 0) break;
            len += n;
        }
        mic.release();
        recording = false;
        runOnUiThread(() -> record.setEnabled(false));
        say("Atpažįstama…");
        long start = System.currentTimeMillis();
        byte[] out = run(Arrays.copyOf(all, Math.max(len, 17600)));
        if (out == null) { ready("Atpažinti nepavyko"); return; }
        String s = new String(out, StandardCharsets.UTF_8).trim();
        runOnUiThread(() -> text.append((text.length() > 0 ? " " : "") + s));
        ready("Paruošta · " + (System.currentTimeMillis() - start) / 1000 + " s");
    }
}
