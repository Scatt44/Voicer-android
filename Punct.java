package lt.voicer;

import ai.onnxruntime.*;
import android.content.Context;
import java.io.*;
import java.lang.reflect.Array;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;

// Skyryba ir didžiosios raidės, viskas telefone
class Punct {
    private final Map<String, Integer> ids = new HashMap<>();
    private final Map<String, Float> scores = new HashMap<>();
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final int bos, eos, unk;
    private float minScore = 0;
    private int maxPiece = 1;

    Punct(Context c) throws Exception {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getAssets().open("vocab.tsv"), StandardCharsets.UTF_8))) {
            String[] h = r.readLine().split("\t");
            bos = Integer.parseInt(h[0]);
            eos = Integer.parseInt(h[1]);
            unk = Integer.parseInt(h[2]);
            String line;
            for (int i = 0; (line = r.readLine()) != null; i++) {
                int t = line.lastIndexOf('\t');
                String piece = line.substring(0, t);
                float s = Float.parseFloat(line.substring(t + 1));
                ids.put(piece, i);
                scores.put(piece, s);
                minScore = Math.min(minScore, s);
                maxPiece = Math.max(maxPiece, piece.length());
            }
        }
        File f = new File(c.getFilesDir(), "punct.onnx");
        try (InputStream in = c.getAssets().open("punct.onnx"); OutputStream out = new FileOutputStream(f)) {
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        }
        session = env.createSession(f.getPath(), new OrtSession.SessionOptions());
    }

    // SentencePiece unigram (Viterbi)
    private List<String> split(String word) {
        String w = "\u2581" + word;
        int n = w.length();
        double[] best = new double[n + 1];
        int[] from = new int[n + 1];
        Arrays.fill(best, -1e30);
        best[0] = 0;
        for (int end = 1; end <= n; end++) {
            for (int start = Math.max(0, end - maxPiece); start < end; start++) {
                Float s = scores.get(w.substring(start, end));
                if (s == null && end - start > 1) continue;
                double v = best[start] + (s != null ? s : minScore - 10);
                if (v > best[end]) { best[end] = v; from[end] = start; }
            }
        }
        LinkedList<String> out = new LinkedList<>();
        for (int end = n; end > 0; end = from[end]) out.addFirst(w.substring(from[end], end));
        return out;
    }

    String fix(String text) throws Exception {
        String clean = text.toLowerCase(new Locale("lt"))
                .replaceAll("(?<!\\d)[.,?!;:]|[.,?!;:](?!\\d)", " ").trim();
        if (clean.isEmpty()) return text;
        StringBuilder result = new StringBuilder();
        List<String> chunk = new ArrayList<>();
        for (String word : clean.split("\\s+")) {
            List<String> pieces = split(word);
            if (chunk.size() + pieces.size() > 120 && !chunk.isEmpty()) {
                infer(chunk, result);
                chunk.clear();
            }
            chunk.addAll(pieces.subList(0, Math.min(pieces.size(), 120)));
        }
        infer(chunk, result);
        String s = result.toString().trim();
        if (s.isEmpty()) return text;
        s = s.substring(0, 1).toUpperCase() + s.substring(1);
        return ".?".indexOf(s.charAt(s.length() - 1)) >= 0 ? s : s.replaceAll(",$", "") + ".";
    }

    private static boolean yes(Object o) {
        return o instanceof Boolean ? (Boolean) o : ((Number) o).intValue() != 0;
    }

    private void infer(List<String> pieces, StringBuilder out) throws Exception {
        long[] in = new long[pieces.size() + 2];
        in[0] = bos;
        for (int i = 0; i < pieces.size(); i++) {
            Integer id = ids.get(pieces.get(i));
            in[i + 1] = id != null ? id : unk;
        }
        in[in.length - 1] = eos;
        try (OnnxTensor t = OnnxTensor.createTensor(env, LongBuffer.wrap(in), new long[]{1, in.length});
             OrtSession.Result r = session.run(Collections.singletonMap("input_ids", t))) {
            // išvestys: pre, post, cap, seg
            Object post = Array.get(r.get(1).getValue(), 0);
            Object cap = Array.get(r.get(2).getValue(), 0);
            for (int i = 0; i < pieces.size(); i++) {
                String p = pieces.get(i);
                Object c = Array.get(cap, i + 1);
                for (int j = 0; j < p.length(); j++) {
                    char ch = p.charAt(j);
                    if (ch == '\u2581') out.append(' ');
                    else out.append(j < Array.getLength(c) && yes(Array.get(c, j)) ? Character.toUpperCase(ch) : ch);
                }
                int mark = ((Number) Array.get(post, i + 1)).intValue();
                if (mark >= 1 && mark <= 3) out.append(".,?".charAt(mark - 1));
            }
        }
    }
}
